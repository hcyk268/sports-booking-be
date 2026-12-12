package dev.booking.sports.ai.tools;

import java.util.function.Supplier;

import dev.booking.sports.shared.exception.ApiException;

public record AiToolResult<T>(boolean success, String code, String message, T data) {
    static <T> AiToolResult<T> execute(Supplier<T> operation) {
        try {
            return new AiToolResult<>(true, "SUCCESS", "Request completed", operation.get());
        }
        catch (ApiException exception) {
            var code = exception.getErrorCode();
            return code.status().is5xxServerError() ? unavailable()
                    : error(code.code(), code.defaultMessage());
        }
        catch (IllegalArgumentException exception) {
            return error("INVALID_TOOL_ARGUMENTS", "Check IDs, ISO dates/times, status, budget unit and pagination; ask the user if unclear");
        }
        catch (RuntimeException exception) {
            return unavailable();
        }
    }

    static <T> AiToolResult<T> error(String code, String message) {
        return new AiToolResult<>(false, code, message, null);
    }

    private static <T> AiToolResult<T> unavailable() {
        return error("TOOL_UNAVAILABLE", "The query is temporarily unavailable; no successful result was obtained");
    }
}
