package dev.booking.sports.court.publicapi;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public record CourtDailySchedule(
        UUID courtId,
        LocalDate date,
        String currency,
        List<Slot> slots) {

    public CourtDailySchedule {
        slots = List.copyOf(slots);
    }

    public record Slot(
            LocalTime startTime,
            LocalTime endTime,
            BigDecimal totalPrice,
            boolean priceConfigured,
            boolean closed) {
    }
}
