package dev.booking.sports.booking.domain.event;

import java.time.Instant;
import java.util.UUID;

public record BookingCompletedEvent(UUID bookingId, String bookingCode, UUID customerId, Instant completedAt) {}
