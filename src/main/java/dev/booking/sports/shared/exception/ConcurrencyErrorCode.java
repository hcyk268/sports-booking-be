package dev.booking.sports.shared.exception;

import org.springframework.http.HttpStatus;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum ConcurrencyErrorCode implements ErrorCode {

    OPTIMISTIC_LOCK_CONFLICT(
            HttpStatus.CONFLICT,
            "Resource was modified by another request; reload and retry");

    private final HttpStatus status;
    private final String defaultMessage;

    @Override
    public String code() {
        return name();
    }
}
