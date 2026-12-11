package dev.booking.sports.ai.infrastructure.llm;

import org.springframework.http.HttpStatus;

import dev.booking.sports.shared.exception.ErrorCode;

public enum LlmErrorCode implements ErrorCode {
    LLM_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "LLM is not enabled"),
    LLM_UPSTREAM_ERROR(HttpStatus.BAD_GATEWAY, "The AI provider request failed"),
    LLM_TOOL_LIMIT(HttpStatus.BAD_GATEWAY, "The assistant could not complete within the tool-call limit"),
    LLM_CONTEXT_LIMIT(HttpStatus.PAYLOAD_TOO_LARGE, "The request exceeds the configured AI context budget"),
    LLM_CONTEXT_COMPACTION_REQUIRED(HttpStatus.CONFLICT, "Conversation history must be compacted before continuing"),
    LLM_INVALID_CONTEXT(HttpStatus.CONFLICT, "Conversation context is incomplete or inconsistent"),
    LLM_INVALID_STRUCTURED_OUTPUT(HttpStatus.BAD_GATEWAY, "The AI provider did not return output matching the required format"),
    LLM_INVALID_RESPONSE(HttpStatus.BAD_GATEWAY, "The AI provider did not return a usable response");

    private final HttpStatus status;
    private final String message;

    LlmErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public String code() { return name(); }
    public HttpStatus status() { return status; }
    public String defaultMessage() { return message; }
}
