package dev.booking.sports.ai.application.actions;

import org.springframework.http.HttpStatus;
import dev.booking.sports.shared.exception.ErrorCode;

public enum AiActionErrorCode implements ErrorCode {
    AI_ACTION_CUSTOMER_REQUIRED(HttpStatus.FORBIDDEN, "A customer account is required to decide proposals"),
    AI_ACTION_NOT_FOUND(HttpStatus.NOT_FOUND, "Action not found"),
    AI_ACTION_DECISION_CONFLICT(HttpStatus.CONFLICT, "This action has already been resolved with a different decision"),
    AI_ACTION_EXPIRED(HttpStatus.GONE, "This proposal has expired; prepare a new proposal"),
    AI_ACTION_INVALID_PAYLOAD(HttpStatus.CONFLICT, "This proposal cannot be executed; prepare a new proposal"),
    AI_ACTION_EXECUTION_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "The action could not be executed");
    private final HttpStatus status;
    private final String message;
    AiActionErrorCode(HttpStatus status, String message) { this.status = status; this.message = message; }
    public String code() { return name(); }
    public HttpStatus status() { return status; }
    public String defaultMessage() { return message; }
}
