package dev.booking.sports.booking.publicapi;

import java.time.Instant;
import java.util.UUID;

public interface BookingReminderEligibility {
    boolean canRemind(UUID bookingId, UUID customerId, Instant startAt);
}
