package dev.booking.sports.ai.api.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** Public proposal data used by the booking preparation tools. */
public record AiActionSummary(UUID courtId, String courtName, UUID bookingId, String bookingCode,
                              List<Slot> slots, BigDecimal totalAmount, String currency, String bookingStatus,
                              String paymentMethod, String checkoutMode, String cancellationReason, String notice) {
    public record Slot(UUID courtId, LocalDate date, LocalTime startTime, LocalTime endTime, BigDecimal amount) { }
}
