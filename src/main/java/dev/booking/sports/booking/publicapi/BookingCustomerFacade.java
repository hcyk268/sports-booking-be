package dev.booking.sports.booking.publicapi;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import dev.booking.sports.shared.api.PageResponse;

/** Read-only availability and strictly customer-owned booking queries. */
public interface BookingCustomerFacade {
    Availability getCourtAvailability(UUID courtId, LocalDate date);
    PageResponse<BookingDetails> listMyBookings(UUID customerId, String status, LocalDate date, int page, int size);
    BookingDetails getMyBooking(UUID customerId, UUID bookingId);

    record Availability(UUID courtId, LocalDate date, String zoneId, String currency, List<AvailableSlot> slots) { }
    record AvailableSlot(LocalTime startTime, LocalTime endTime, BigDecimal totalPrice,
                         boolean priceConfigured, boolean closed, boolean available, String unavailableReason) { }
    record BookingDetails(UUID id, String bookingCode, String status, BigDecimal totalAmount, String currency,
                          Instant holdExpiresAt, Instant confirmedAt, Instant cancelledAt, Instant completedAt,
                          String zoneId, List<BookedSlot> slots) { }
    record BookedSlot(UUID courtId, Instant startAt, Instant endAt, BigDecimal priceAmount,
                      String currency, String status) { }
}
