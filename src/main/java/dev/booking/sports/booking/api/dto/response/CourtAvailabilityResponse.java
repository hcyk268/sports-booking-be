package dev.booking.sports.booking.api.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public record CourtAvailabilityResponse(
        UUID courtId,
        LocalDate date,
        String currency,
        List<Slot> slots) {

    public record Slot(
            LocalTime startTime,
            LocalTime endTime,
            BigDecimal totalPrice,
            boolean priceConfigured,
            boolean closed,
            boolean available,
            UnavailableReason unavailableReason) {
    }

    public enum UnavailableReason {
        // Occupancy reasons are ordered from highest to lowest display priority.
        BOOKED,
        PENDING_PAYMENT,
        HELD,
        PAST,
        CLOSED,
        PRICE_NOT_CONFIGURED
    }
}
