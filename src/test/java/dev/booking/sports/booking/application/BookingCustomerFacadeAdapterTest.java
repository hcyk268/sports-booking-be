package dev.booking.sports.booking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import dev.booking.sports.booking.api.dto.response.CourtAvailabilityResponse;
import dev.booking.sports.booking.api.error.BookingErrorCode;
import dev.booking.sports.booking.config.BookingProperties;
import dev.booking.sports.booking.domain.enums.BookingStatus;
import dev.booking.sports.booking.domain.model.Booking;
import dev.booking.sports.booking.domain.repository.BookingRepository;
import dev.booking.sports.court.publicapi.CourtFacade;
import dev.booking.sports.shared.exception.ApiException;
import tools.jackson.databind.json.JsonMapper;

class BookingCustomerFacadeAdapterTest {
    private final BookingRepository repository = mock(BookingRepository.class);
    private final BookingProperties properties = new BookingProperties(ZoneId.of("Asia/Ho_Chi_Minh"));
    private final CourtAvailabilityService availability = mock(CourtAvailabilityService.class);
    private final BookingCustomerFacadeAdapter facade = new BookingCustomerFacadeAdapter(availability,
            new BookingQueryService(repository, properties, mock(CourtFacade.class)), properties);

    @Test
    void deniesOtherCustomersBookingUsingRealOwnershipPolicy() {
        var id = UUID.randomUUID();
        var booking = mock(Booking.class);
        when(booking.getCustomerId()).thenReturn(UUID.randomUUID());
        when(repository.findWithSlotsById(id)).thenReturn(Optional.of(booking));
        assertThatThrownBy(() -> facade.getMyBooking(UUID.randomUUID(), id))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(BookingErrorCode.BOOKING_NOT_FOUND));
    }

    @Test
    void ownBookingSummaryDoesNotExposeCustomerOrCancellationActor() {
        var id = UUID.randomUUID();
        var owner = UUID.randomUUID();
        var booking = mock(Booking.class);
        when(booking.getId()).thenReturn(id);
        when(booking.getCustomerId()).thenReturn(owner);
        when(booking.getStatus()).thenReturn(BookingStatus.HELD);
        when(booking.getSlots()).thenReturn(List.of());
        when(repository.findWithSlotsById(id)).thenReturn(Optional.of(booking));
        var result = facade.getMyBooking(owner, id);
        assertThat(result.id()).isEqualTo(id);
        assertThat(result.status()).isEqualTo("HELD");
        assertThat(JsonMapper.builder().build().writeValueAsString(result))
                .doesNotContain("customerId", "cancelledBy", owner.toString());
    }

    @Test
    void availabilityRetainsOccupancyReasonAndBusinessTimezone() {
        var id = UUID.randomUUID();
        var day = LocalDate.of(2026, 12, 11);
        var slot = new CourtAvailabilityResponse.Slot(java.time.LocalTime.of(19, 0), java.time.LocalTime.of(20, 0),
                java.math.BigDecimal.TEN, true, false, false, CourtAvailabilityResponse.UnavailableReason.HELD);
        when(availability.getAvailability(id, day)).thenReturn(new CourtAvailabilityResponse(id, day, "VND", List.of(slot)));
        var result = facade.getCourtAvailability(id, day);
        assertThat(result.zoneId()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(result.slots().getFirst().available()).isFalse();
        assertThat(result.slots().getFirst().unavailableReason()).isEqualTo("HELD");
    }
}
