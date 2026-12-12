package dev.booking.sports.ai.api.dto;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** Original proposal plus an immutable public execution receipt; no quotation snapshots or signed checkout forms. */
public record AiActionDecisionResponse(AiActionResponse<?> action, Instant resolvedAt, JsonNode result, String errorCode) { }
