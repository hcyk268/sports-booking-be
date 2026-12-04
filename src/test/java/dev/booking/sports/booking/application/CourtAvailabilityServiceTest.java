package dev.booking.sports.booking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.booking.sports.booking.api.dto.response.CourtAvailabilityResponse.UnavailableReason;
import dev.booking.sports.booking.config.BookingProperties;
import dev.booking.sports.booking.domain.enums.BookingSlotStatus;
import dev.booking.sports.booking.domain.model.Booking;
import dev.booking.sports.booking.domain.model.BookingSlot;
import dev.booking.sports.booking.domain.repository.BookingSlotRepository;
import dev.booking.sports.court.publicapi.CourtDailySchedule;
import dev.booking.sports.court.publicapi.CourtFacade;

@ExtendWith(MockitoExtension.class)
class CourtAvailabilityServiceTest {

    private static final UUID COURT = UUID.randomUUID();
    private static final LocalDate DATE = LocalDate.of(2030, 1, 2);
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant NOW = DATE.atTime(7, 0).atZone(ZONE).toInstant();
    private static final BigDecimal PRICE = new BigDecimal("200000");

    @Mock private CourtFacade courts;
    @Mock private BookingSlotRepository bookings;
    private CourtAvailabilityService service;
    private MockedStatic<Instant> time;

    @BeforeEach
    void setUp() {
        service = new CourtAvailabilityService(courts, bookings, new BookingProperties(ZONE));
        time = mockStatic(Instant.class, CALLS_REAL_METHODS);
        time.when(Instant::now).thenReturn(NOW);
    }

    @AfterEach
    void tearDown() {
        time.close();
    }

    @Test
    void returnsPricesAndAvailabilityUsingOneOccupancyQueryForTheLocalDay() {
        schedule(slot(8, 9, true, false), slot(9, 10, true, false));
        occupancy(List.of());

        var response = service.getAvailability(COURT, DATE);

        assertThat(response.courtId()).isEqualTo(COURT);
        assertThat(response.date()).isEqualTo(DATE);
        assertThat(response.currency()).isEqualTo("VND");
        assertThat(response.slots()).hasSize(2).allSatisfy(slot -> {
            assertThat(slot.available()).isTrue();
            assertThat(slot.unavailableReason()).isNull();
            assertThat(slot.totalPrice()).isEqualByComparingTo(PRICE);
        });
        verify(bookings).findOverlapping(COURT,
                Instant.parse("2030-01-01T17:00:00Z"), Instant.parse("2030-01-02T17:00:00Z"),
                List.of(BookingSlotStatus.HELD, BookingSlotStatus.PENDING_PAYMENT, BookingSlotStatus.CONFIRMED));
    }

    @ParameterizedTest
    @EnumSource(value = BookingSlotStatus.class, names = {"HELD", "PENDING_PAYMENT", "CONFIRMED"})
    void blocksPartialOverlapsIncludingExpiredHoldsAwaitingWorkerRelease(BookingSlotStatus status) {
        schedule(slot(8, 10, true, false));
        // The deadline has already passed; the persisted occupying status still blocks creation.
        var booking = heldBooking(9, 11);
        if (status == BookingSlotStatus.PENDING_PAYMENT) {
            booking.startPayment(NOW.minusSeconds(120));
        } else if (status == BookingSlotStatus.CONFIRMED) {
            booking.confirm(NOW.minusSeconds(120));
        }
        assertThat(booking.getHoldExpiresAt()).isBefore(NOW);
        occupancy(booking.getSlots());

        var slot = service.getAvailability(COURT, DATE).slots().getFirst();

        assertThat(slot.available()).isFalse();
        assertThat(slot.unavailableReason()).isEqualTo(status == BookingSlotStatus.CONFIRMED
                ? UnavailableReason.BOOKED : UnavailableReason.valueOf(status.name()));
    }

    @Test
    void adjacentIntervalsDoNotBlockEachOther() {
        schedule(slot(8, 9, true, false), slot(9, 10, true, false), slot(10, 11, true, false));
        occupancy(heldBooking(9, 10).getSlots());

        var slots = service.getAvailability(COURT, DATE).slots();

        assertThat(slots).extracting(slot -> slot.available()).containsExactly(true, false, true);
    }

    @Test
    void reportsPastClosedAndUnpricedSlotsWithoutMakingThemAvailable() {
        schedule(slot(6, 7, true, false), slot(7, 8, true, false),
                slot(8, 9, true, true), slot(9, 10, false, false));
        occupancy(List.of());

        var slots = service.getAvailability(COURT, DATE).slots();

        assertThat(slots).allSatisfy(slot -> assertThat(slot.available()).isFalse());
        assertThat(slots).extracting(slot -> slot.unavailableReason()).containsExactly(
                UnavailableReason.PAST, UnavailableReason.PAST,
                UnavailableReason.CLOSED, UnavailableReason.PRICE_NOT_CONFIGURED);
        assertThat(slots.get(2).closed()).isTrue();
        assertThat(slots.get(3).priceConfigured()).isFalse();
        assertThat(slots.get(3).totalPrice()).isNull();
    }

    @Test
    void showsConfirmedOccupancyWhenChangedScheduleOverlapsSeveralReservations() {
        schedule(slot(8, 11, false, true));
        var held = heldBooking(8, 9);
        var pending = heldBooking(9, 10);
        pending.startPayment(NOW.minusSeconds(120));
        var confirmed = heldBooking(10, 11);
        confirmed.confirm(NOW.minusSeconds(120));
        occupancy(List.of(held.getSlots().getFirst(), pending.getSlots().getFirst(),
                confirmed.getSlots().getFirst()));

        var slot = service.getAvailability(COURT, DATE).slots().getFirst();

        assertThat(slot.available()).isFalse();
        assertThat(slot.unavailableReason()).isEqualTo(UnavailableReason.BOOKED);
        assertThat(slot.closed()).isTrue();
    }

    @Test
    void returnsEmptySlotsForDayOffWithoutQueryingBookings() {
        schedule();

        assertThat(service.getAvailability(COURT, DATE).slots()).isEmpty();

        verifyNoInteractions(bookings);
    }

    @Test
    void usesConfiguredTimezoneAcrossDaylightSavingBoundary() {
        LocalDate date = LocalDate.of(2030, 3, 10);
        service = new CourtAvailabilityService(courts, bookings,
                new BookingProperties(ZoneId.of("America/New_York")));
        when(courts.getDailySchedule(COURT, date)).thenReturn(
                new CourtDailySchedule(COURT, date, "VND", List.of(slot(8, 9, true, false))));
        occupancy(List.of());

        service.getAvailability(COURT, date);

        Instant dayStart = Instant.parse("2030-03-10T05:00:00Z");
        Instant nextDayStart = Instant.parse("2030-03-11T04:00:00Z");
        verify(bookings).findOverlapping(eq(COURT), eq(dayStart), eq(nextDayStart), any());
    }

    private void schedule(CourtDailySchedule.Slot... slots) {
        when(courts.getDailySchedule(COURT, DATE))
                .thenReturn(new CourtDailySchedule(COURT, DATE, "VND", List.of(slots)));
    }

    private void occupancy(List<BookingSlot> slots) {
        when(bookings.findOverlapping(eq(COURT), any(), any(), any())).thenReturn(slots);
    }

    private CourtDailySchedule.Slot slot(int startHour, int endHour, boolean priced, boolean closed) {
        return new CourtDailySchedule.Slot(LocalTime.of(startHour, 0), LocalTime.of(endHour, 0),
                priced ? PRICE : null, priced, closed);
    }

    private Booking heldBooking(int startHour, int endHour) {
        return Booking.hold("BK-TEST", UUID.randomUUID(), "VND", "test-key", "a".repeat(64),
                NOW.minusSeconds(60), NOW.minusSeconds(600), List.of(new BookingSlot.Spec(COURT,
                        DATE.atTime(startHour, 0).atZone(ZONE).toInstant(),
                        DATE.atTime(endHour, 0).atZone(ZONE).toInstant(), PRICE)));
    }
}
