package dev.booking.sports.booking.domain.event;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record BookingReminderDueEvent(UUID bookingId, String bookingCode, UUID customerId,
        Instant startAt, List<BookingSlotSnapshot> slots) {
    public BookingReminderDueEvent {
        Objects.requireNonNull(bookingId);
        Objects.requireNonNull(bookingCode);
        Objects.requireNonNull(customerId);
        Objects.requireNonNull(startAt);
        slots = List.copyOf(slots);
        if (slots.isEmpty() || !startAt.equals(slots.stream().map(BookingSlotSnapshot::startAt)
                .min(Instant::compareTo).orElseThrow())) {
            throw new IllegalArgumentException("Reminder must reference the first slot");
        }
    }
}
