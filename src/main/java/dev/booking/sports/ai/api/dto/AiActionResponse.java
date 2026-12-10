package dev.booking.sports.ai.api.dto;

import java.time.Instant;
import java.util.UUID;

import dev.booking.sports.ai.domain.action.AiAction.Status;
import dev.booking.sports.ai.domain.action.AiAction.Type;

/** Safe for the model and confirmation UI: no actor IDs, internal keys or signed checkout fields. */
public record AiActionResponse<T>(UUID actionId, Type type, Status status, Instant createdAt,
                                  Instant expiresAt, T data) {
}
