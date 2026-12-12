package dev.booking.sports.booking.publicapi;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** Customer-scoped quotations and explicitly confirmed operations. Mutation callers must own a transaction. */
public interface BookingActionFacade {
    BookingQuote quoteBooking(UUID customerId, UUID courtId, List<Selection> slots);
    OwnedBooking quoteCancellation(UUID customerId, UUID bookingId);
    OwnedBooking getOwnedBooking(UUID customerId, UUID bookingId);
    BookingResult createConfirmed(UUID customerId, String idempotencyKey, BookingQuote expected);
    BookingResult cancelConfirmed(UUID customerId, OwnedBooking expected, String reason);

    record BookingResult(UUID bookingId, String bookingCode, String status, BigDecimal totalAmount,
                         String currency, Instant holdExpiresAt) { }

    record Selection(LocalDate date, LocalTime startTime, LocalTime endTime) { }
    record QuotedSlot(LocalDate date, LocalTime startTime, LocalTime endTime, BigDecimal amount) { }
    record BookingQuote(UUID courtId, String zoneId, List<QuotedSlot> slots,
                        BigDecimal totalAmount, String currency, Instant earliestStart) { }
    record OwnedSlot(UUID courtId, Instant startAt, Instant endAt, BigDecimal amount, String currency) { }
    record OwnedBooking(UUID bookingId, String bookingCode, Long version, String status,
                        BigDecimal totalAmount, String currency, Instant holdExpiresAt,
                        String zoneId, List<OwnedSlot> slots) { }
}
