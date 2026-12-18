package dev.booking.sports.notification.email;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record BookingReminderReference(UUID bookingId, UUID customerId, Instant startAt) {
    public BookingReminderReference {
        Objects.requireNonNull(bookingId);
        Objects.requireNonNull(customerId);
        Objects.requireNonNull(startAt);
    }
}
