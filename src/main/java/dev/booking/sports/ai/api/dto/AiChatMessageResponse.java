package dev.booking.sports.ai.api.dto;

import java.time.Instant;
import java.util.UUID;
import dev.booking.sports.ai.domain.conversation.AiMessage;

/** Public transcript only; tool arguments/results and internal metadata are not part of widget history. */
public record AiChatMessageResponse(UUID id, UUID runId, long sequenceNumber,
        AiMessage.Role role, String content, Instant createdAt) { }
