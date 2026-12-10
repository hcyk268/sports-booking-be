package dev.booking.sports.booking.application;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import dev.booking.sports.booking.api.dto.response.BookingResponse;
import dev.booking.sports.booking.config.BookingProperties;
import dev.booking.sports.booking.domain.enums.BookingStatus;
import dev.booking.sports.booking.publicapi.BookingCustomerFacade;
import dev.booking.sports.shared.api.PageResponse;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class BookingCustomerFacadeAdapter implements BookingCustomerFacade {
    private final CourtAvailabilityService availability;
    private final BookingQueryService bookings;
    private final BookingProperties properties;

    @Override
    public Availability getCourtAvailability(UUID courtId, LocalDate date) {
        Assert.notNull(courtId, "courtId is required");
        Assert.notNull(date, "date is required");
        var result = availability.getAvailability(courtId, date);
        return new Availability(result.courtId(), result.date(), properties.zoneId().getId(), result.currency(),
                result.slots().stream().map(slot -> new AvailableSlot(slot.startTime(), slot.endTime(),
                        slot.totalPrice(), slot.priceConfigured(), slot.closed(), slot.available(),
                        slot.unavailableReason() == null ? null : slot.unavailableReason().name())).toList());
    }

    @Override
    public PageResponse<BookingDetails> listMyBookings(UUID customerId, String status, LocalDate date, int page, int size) {
        Assert.notNull(customerId, "customerId is required");
        var filter = status == null || status.isBlank() ? null
                : BookingStatus.valueOf(status.strip().toUpperCase(Locale.ROOT));
        var result = bookings.listMyBookings(customerId, filter, date, page, size);
        return new PageResponse<>(result.items().stream().map(this::details).toList(), result.pagination());
    }

    @Override
    public BookingDetails getMyBooking(UUID customerId, UUID bookingId) {
        Assert.notNull(customerId, "customerId is required");
        Assert.notNull(bookingId, "bookingId is required");
        // Deliberately exclude ADMIN/PROVIDER: "my booking" always means customer ownership.
        return details(bookings.getBooking(new BookingViewer(customerId, Set.of(BookingActorRole.CUSTOMER)), bookingId));
    }

    private BookingDetails details(BookingResponse booking) {
        return new BookingDetails(booking.id(), booking.bookingCode(), booking.status().name(), booking.totalAmount(),
                booking.currency(), booking.holdExpiresAt(), booking.confirmedAt(), booking.cancelledAt(),
                booking.completedAt(), properties.zoneId().getId(), booking.slots().stream().map(slot ->
                        new BookedSlot(slot.courtId(), slot.startAt(), slot.endAt(), slot.priceAmount(),
                                slot.currency(), slot.status().name())).toList());
    }
}
