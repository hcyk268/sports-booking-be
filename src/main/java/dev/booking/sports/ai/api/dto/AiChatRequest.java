package dev.booking.sports.ai.api.dto;

import java.util.UUID;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record AiChatRequest(UUID conversationId, @NotNull UUID clientMessageId,
                            @NotBlank @Size(max = 20000) String message) { }
