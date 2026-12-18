package dev.booking.sports.booking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import dev.booking.sports.booking.api.error.BookingErrorCode;
import dev.booking.sports.booking.domain.enums.BookingStatus;
import dev.booking.sports.shared.exception.ApiException;

class BookingCancellationPolicyTest {
    @Test
    void cutoffIsInclusiveAndIndependentOfSlotOrder() {
        Instant start = Instant.parse("2026-12-20T11:00:00Z");
        Instant later = start.plusSeconds(86400);
        BookingCancellationPolicy.requireCancellable(BookingStatus.CONFIRMED,
                Stream.of(later, start), start.minusNanos(1));
        assertThatThrownBy(() -> BookingCancellationPolicy.requireCancellable(
                BookingStatus.CONFIRMED, Stream.of(later, start), start))
                .isInstanceOfSatisfying(ApiException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(BookingErrorCode.BOOKING_ALREADY_STARTED));
    }
}
