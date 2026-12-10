package dev.booking.sports.ai.application.actions;

import org.springframework.stereotype.Component;
import dev.booking.sports.ai.api.dto.AiActionResponse;
import dev.booking.sports.ai.domain.action.AiAction;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;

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
}
