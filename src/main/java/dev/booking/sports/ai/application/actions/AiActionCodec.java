package dev.booking.sports.ai.application.actions;

import org.springframework.stereotype.Component;
import dev.booking.sports.ai.api.dto.AiActionResponse;
import dev.booking.sports.ai.domain.action.AiAction;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;
import dev.booking.sports.shared.exception.ApiException;
import tools.jackson.core.JacksonException;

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

    public <T> T data(AiAction action, Class<T> type) {
        try {
            // Read the original JSON directly into the typed payload so approved BigDecimal prices never pass through double nodes.
            AiActionPayload<T> payload = mapper.readValue(action.getPayload(),
                    mapper.getTypeFactory().constructParametricType(AiActionPayload.class, type));
            if (payload == null || payload.schemaVersion() != 2 || payload.data() == null) {
                throw new ApiException(AiActionErrorCode.AI_ACTION_INVALID_PAYLOAD);
            }
            return payload.data();
        }
        catch (JacksonException | IllegalArgumentException invalid) {
            throw new ApiException(AiActionErrorCode.AI_ACTION_INVALID_PAYLOAD);
        }
    }

    public String result(Object result) { return mapper.writeValueAsString(result); }
    public JsonNode result(AiAction action) { return action.getResultPayload() == null ? null : mapper.readTree(action.getResultPayload()); }
}
