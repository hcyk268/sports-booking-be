package dev.booking.sports.ai.infrastructure.llm;

import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.Assert;

import dev.booking.sports.shared.exception.ApiException;

/** Shared transport/model; prompts and conversation state belong to each caller. */
public final class LlmClient {
    private final ObjectProvider<ChatClient> chatClients;

    LlmClient(ObjectProvider<ChatClient> chatClients) {
        this.chatClients = chatClients;
    }

    public String chat(String message) {
        Assert.hasText(message, "message must not be blank");
        return chat(List.of(new UserMessage(message)));
    }

    public String chat(List<Message> messages) {
        return chat(messages, List.of(), Map.of());
    }

    public String chat(List<Message> messages, List<ToolCallback> tools, Map<String, Object> context) {
        Assert.notEmpty(messages, "messages must not be empty");
        Assert.noNullElements(messages, "messages must not contain null");
        var response = call(new Prompt(List.copyOf(messages)), tools, context);
        var text = response.getResult().getOutput().getText();
        if (text == null || text.isBlank()) {
            throw new ApiException(LlmErrorCode.LLM_INVALID_RESPONSE);
        }
        return text;
    }

    /** Returns the complete response, including usage metadata and finish reason. */
    public ChatResponse call(Prompt prompt) {
        return call(prompt, List.of(), Map.of());
    }

    public ChatResponse call(Prompt prompt, List<ToolCallback> tools, Map<String, Object> context) {
        Assert.notNull(prompt, "prompt must not be null");
        Assert.notEmpty(prompt.getInstructions(), "prompt must contain messages");
        var client = chatClients.getIfAvailable();
        if (client == null) {
            throw new ApiException(LlmErrorCode.LLM_UNAVAILABLE);
        }
        ChatResponse response;
        try {
            response = client.prompt(prompt).toolCallbacks(List.copyOf(tools))
                    .toolContext(Map.copyOf(context)).call().chatResponse();
        }
        catch (RuntimeException exception) {
            // Provider exceptions can contain credentials, prompts or response bodies.
            throw new ApiException(LlmErrorCode.LLM_UPSTREAM_ERROR);
        }
        if (response == null || response.getResults().isEmpty()) {
            throw new ApiException(LlmErrorCode.LLM_INVALID_RESPONSE);
        }
        if (response.getResults().stream().anyMatch(result -> ToolCallLimitExceededException.FINISH_REASON
                .equals(result.getMetadata().getFinishReason()))) {
            throw new ApiException(LlmErrorCode.LLM_TOOL_LIMIT);
        }
        return response;
    }
}
