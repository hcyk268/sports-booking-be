package dev.booking.sports.ai.application.context;

import java.util.List;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.content.MediaContent;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.util.JacksonUtils;

import dev.booking.sports.ai.config.AiContextProperties;

/** Token estimates include protocol overhead; toolContext is server-only and is never counted or serialized. */
public final class AiTokenBudget {

    private final AiContextProperties properties;
    private final TokenCountEstimator estimator;

    public AiTokenBudget(AiContextProperties properties, TokenCountEstimator estimator) {
        this.properties = properties;
        this.estimator = estimator;
    }

    public AiContextProperties properties() { return properties; }

    public Estimate estimate(List<Message> messages, List<ToolCallback> tools, String responseSchema) {
        long messageTokens = 3; // End-of-prompt framing, in addition to the safety margin.
        for (var message : messages) {
            messageTokens += 8;
            messageTokens += message instanceof MediaContent media ? estimator.estimate(media) : estimator.estimate(message.getText());
            if (message instanceof AssistantMessage assistant) {
                for (var call : assistant.getToolCalls()) messageTokens += 8L + countJson(call);
            }
            if (message instanceof ToolResponseMessage responses) {
                for (var response : responses.getResponses()) messageTokens += 8L + countJson(response);
            }
        }
        long toolTokens = 0;
        for (var tool : tools) {
            var definition = tool.getToolDefinition();
            toolTokens += 32L + estimator.estimate(definition.name()) + estimator.estimate(definition.description())
                    + estimator.estimate(definition.inputSchema());
        }
        long schemaTokens = responseSchema == null || responseSchema.isBlank() ? 0 : 32L + estimator.estimate(responseSchema);
        return new Estimate(messageTokens, toolTokens, schemaTokens);
    }

    private int countJson(Object value) {
        return estimator.estimate(JacksonUtils.getDefaultJsonMapper().writeValueAsString(value));
    }

    public record Estimate(long messageTokens, long toolSchemaTokens, long responseSchemaTokens) {
        public long totalInputTokens() { return messageTokens + toolSchemaTokens + responseSchemaTokens; }
    }
}
