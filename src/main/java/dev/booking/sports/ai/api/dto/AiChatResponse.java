package dev.booking.sports.ai.api.dto;

import java.util.List;
import java.util.UUID;
import dev.booking.sports.ai.domain.conversation.AiChatRun;

public record AiChatResponse(UUID conversationId, UUID clientMessageId, UUID runId,
                             AiChatRun.Status status, String message,
                             List<AiActionResponse<?>> actions, String errorCode) {
    public AiChatResponse { actions = List.copyOf(actions); }
}
