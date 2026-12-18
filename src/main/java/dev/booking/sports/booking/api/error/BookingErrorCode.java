package dev.booking.sports.booking.api.error;

import org.springframework.http.HttpStatus;

import dev.booking.sports.shared.exception.ErrorCode;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum BookingErrorCode implements ErrorCode {

    BOOKING_NOT_FOUND(HttpStatus.NOT_FOUND, "Booking does not exist"),

    BOOKING_ACCESS_DENIED(HttpStatus.FORBIDDEN, "You cannot manage this booking"),

    INVALID_BOOKING_SLOTS(HttpStatus.BAD_REQUEST, "Booking slots are invalid"),

    BOOKING_SLOT_NOT_BOOKABLE(HttpStatus.CONFLICT, "One or more selected slots are not bookable"),

    BOOKING_SLOT_UNAVAILABLE(HttpStatus.CONFLICT, "One or more selected slots are no longer available"),

    BOOKING_CANCELLATION_NOT_ALLOWED(HttpStatus.CONFLICT, "Booking cannot be cancelled in its current state"),

    BOOKING_ALREADY_STARTED(HttpStatus.CONFLICT, "Booking cannot be cancelled once the first slot has started"),

    BOOKING_COMPLETION_NOT_ALLOWED(HttpStatus.CONFLICT, "Only confirmed bookings whose slots have ended can be completed"),

    BOOKING_PAYMENT_NOT_ALLOWED(HttpStatus.CONFLICT, "Booking is not open for payment"),

    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT,"Idempotency key was already used with a different request"),

    IDEMPOTENCY_REQUEST_IN_PROGRESS(HttpStatus.CONFLICT, "A booking request with this idempotency key is already being processed"),

    INVALID_BOOKING_PAGINATION(HttpStatus.BAD_REQUEST, "Page must be non-negative and size must be between 1 and 100");

    private final HttpStatus status;
    private final String defaultMessage;

    @Override
    public String code() {
        return name();
    }
}
