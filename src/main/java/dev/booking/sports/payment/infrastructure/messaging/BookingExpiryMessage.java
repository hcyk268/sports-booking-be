package dev.booking.sports.payment.infrastructure.messaging;

import java.util.UUID;

import dev.booking.sports.booking.domain.event.BookingExpiredEvent;
import dev.booking.sports.booking.domain.event.BookingOutboxMessageTypes;

public record BookingExpiryMessage(UUID eventId, String aggregateType, String aggregateId,
        String eventType, int eventVersion, BookingExpiredEvent payload) {

    public BookingExpiryMessage {
        if (eventId == null || payload == null
                || !BookingOutboxMessageTypes.BOOKING_AGGREGATE_TYPE.equals(aggregateType)
                || !BookingOutboxMessageTypes.BOOKING_EXPIRED.equals(eventType)
                || eventVersion != BookingOutboxMessageTypes.EVENT_VERSION
                || !payload.bookingId().toString().equals(aggregateId)) {
            throw new IllegalArgumentException("Invalid booking expiry envelope");
        }
    }
}
