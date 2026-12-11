package dev.booking.sports.ai.application.actions;

import org.springframework.stereotype.Component;
import dev.booking.sports.ai.api.dto.AiActionResponse;
import dev.booking.sports.ai.domain.action.AiAction;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;

@Component
@RequiredArgsConstructor
public class AiActionCodec {

    private final ObjectMapper mapper;

    public String encode(AiActionPayload<?> payload) {
        return mapper.writeValueAsString(payload);
    }

    public <T> AiActionResponse<T> response(AiAction action, T data) {
        return new AiActionResponse<>(action.getId(), action.getType(), action.getStatus(),
                action.getCreatedAt(), action.getExpiresAt(), data);
    }

    /** Only the public proposal summary is exposed; internal quote snapshots remain in persistence. */
    public AiActionResponse<JsonNode> response(AiAction action) {
        var payload = mapper.readTree(action.getPayload());
        var data = payload.path("data").get("summary");
        if (data == null || data.isNull()) throw new IllegalStateException("Proposal response data is missing");
        return response(action, data);
    }
}
