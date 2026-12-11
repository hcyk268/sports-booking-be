package dev.booking.sports.ai.api.dto;

import java.time.Instant;
import java.util.UUID;

public record AiConversationResponse(UUID id, Instant createdAt, Instant updatedAt, long lastMessageSequence) { }
