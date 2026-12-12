package dev.booking.sports.ai.api.dto;

import java.util.UUID;
import dev.booking.sports.ai.application.chat.AiChatRunContext;

/** SSE payloads contain public progress only, never tool arguments/results or backend actor context. */
public record AiChatEvent(String type, UUID conversationId, UUID runId, Object data) {
    public static AiChatEvent tool(String type, AiChatRunContext scope, String callId, String name) {
        return new AiChatEvent(type, scope.conversationId(), scope.runId(), new ToolProgress(callId, name));
    }
    public static AiChatEvent result(AiChatResponse response) {
        String type = switch (response.status()) {
            case COMPLETED -> "run.completed";
            case FAILED -> "run.failed";
            case CANCELLED -> "run.cancelled";
            default -> "run.snapshot";
        };
        return new AiChatEvent(type, response.conversationId(), response.runId(), response);
    }
    public record ToolProgress(String toolCallId, String toolName) { }
    public record Started(UUID clientMessageId) { }
}
