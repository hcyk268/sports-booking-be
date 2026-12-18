package dev.booking.sports.booking.application;

import java.time.Instant;
import java.util.stream.Stream;

import dev.booking.sports.booking.api.error.BookingErrorCode;
import dev.booking.sports.booking.domain.enums.BookingStatus;
import dev.booking.sports.shared.exception.ApiException;

final class BookingCancellationPolicy {
    private BookingCancellationPolicy() {}

    static void requireCancellable(BookingStatus status, Stream<Instant> slotStarts, Instant now) {
        if (status.isTerminal()) {
            throw new ApiException(BookingErrorCode.BOOKING_CANCELLATION_NOT_ALLOWED);
        }
        // Cancellation applies to the entire booking, even when slots span multiple days.
        Instant firstStart = slotStarts.min(Instant::compareTo)
                .orElseThrow(() -> new ApiException(BookingErrorCode.BOOKING_CANCELLATION_NOT_ALLOWED));
        if (!now.isBefore(firstStart)) {
            throw new ApiException(BookingErrorCode.BOOKING_ALREADY_STARTED);
        }
    }
}
