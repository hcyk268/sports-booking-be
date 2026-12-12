package dev.booking.sports.ai.application.chat;

import org.springframework.http.HttpStatus;
import dev.booking.sports.shared.exception.ErrorCode;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum AiChatErrorCode implements ErrorCode {
    AI_CHAT_AUTHENTICATION_REQUIRED(HttpStatus.UNAUTHORIZED, "Sign in to use conversation chat"),
    AI_CHAT_INVALID_REQUEST(HttpStatus.BAD_REQUEST, "A client message UUID and a nonblank message of at most 20000 characters are required"),
    AI_CHAT_INVALID_PAGINATION(HttpStatus.BAD_REQUEST, "Page must be between 0 and 10000 and size between 1 and 50"),
    AI_CHAT_NOT_FOUND(HttpStatus.NOT_FOUND, "Conversation or run not found"),
    AI_CHAT_REQUEST_CONFLICT(HttpStatus.CONFLICT, "This client message ID belongs to a different request"),
    AI_CHAT_BUSY(HttpStatus.CONFLICT, "This conversation already has an active run"),
    AI_CHAT_DAILY_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "Bạn đã đạt giới hạn 20 tin nhắn hôm nay. Vui lòng thử lại vào ngày mai."),
    AI_CHAT_STREAM_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "Too many active chat streams"),
    AI_CHAT_STREAM_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Chat streaming is unavailable"),
    AI_CHAT_SUMMARY_CONFLICT(HttpStatus.CONFLICT, "Conversation summary changed during compaction"),
    AI_CHAT_TRACE_INVALID(HttpStatus.BAD_GATEWAY, "The assistant returned an inconsistent tool exchange"),
    AI_CHAT_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "The chat run could not be completed");

    private final HttpStatus status;
    private final String defaultMessage;
    public String code() { return name(); }
}
