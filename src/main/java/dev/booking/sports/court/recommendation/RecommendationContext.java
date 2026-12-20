package dev.booking.sports.court.recommendation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;

import dev.booking.sports.court.api.error.CourtErrorCode;
import dev.booking.sports.shared.exception.ApiException;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;

public record RecommendationContext(
        @Size(max = 100) String city,
        UUID sportId,
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
        @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime startTime,
        @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime endTime,
        @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal maxPrice,
        @Size(max = 30) String sportCode,
        @Size(max = 255) String keyword) {

    public RecommendationContext(String city, UUID sportId, LocalDate date,
            LocalTime startTime, LocalTime endTime, BigDecimal maxPrice) {
        this(city, sportId, date, startTime, endTime, maxPrice, null, null);
    }

    void validate() {
        boolean hasTimes = startTime != null || endTime != null;
        if ((date == null && (hasTimes || maxPrice != null))
                || (hasTimes && (startTime == null || endTime == null
                        || !startTime.isBefore(endTime)
                        || startTime.getSecond() != 0 || startTime.getNano() != 0
                        || endTime.getSecond() != 0 || endTime.getNano() != 0))) {
            throw new ApiException(CourtErrorCode.INVALID_COURT_SEARCH_FILTER);
        }
    }
}
