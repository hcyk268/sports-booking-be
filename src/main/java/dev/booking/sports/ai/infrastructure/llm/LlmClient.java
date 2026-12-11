package dev.booking.sports.ai.infrastructure.llm;

import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.Ordered;
import org.springframework.util.Assert;

import dev.booking.sports.shared.exception.ApiException;
import jakarta.validation.Validator;
import tools.jackson.core.JacksonException;

/** Shared transport/model; prompts and conversation state belong to each caller. */
public final class LlmClient {

    private static final CallAdvisor STRUCTURED_RESPONSE_VALIDATION = new StructuredResponseValidation();
    private final ObjectProvider<ChatClient> chatClients;
    private final Validator outputValidator;

    LlmClient(ObjectProvider<ChatClient> chatClients, Validator outputValidator) {
        this.chatClients = chatClients;
        this.outputValidator = outputValidator;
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

    public <T> T callStructured(Prompt prompt, Class<T> outputType) {
        return callStructured(prompt, List.of(), Map.of(), outputType);
    }

    public <T> T callStructured(Prompt prompt, List<ToolCallback> tools,
                                Map<String, Object> context, Class<T> outputType) {
        Assert.notNull(outputType, "outputType must not be null");
        return callStructured(prompt, tools, context, ParameterizedTypeReference.forType(outputType));
    }

    public <T> T callStructured(Prompt prompt, List<ToolCallback> tools, Map<String, Object> context,
            ParameterizedTypeReference<T> outputType) {
        Assert.notNull(prompt, "prompt must not be null");
        Assert.notEmpty(prompt.getInstructions(), "prompt must contain messages");
        Assert.notNull(outputType, "outputType must not be null");
        var client = requireClient();
        try {
            T result = client.prompt(prompt).toolCallbacks(List.copyOf(tools)).toolContext(Map.copyOf(context))
                    .advisors(STRUCTURED_RESPONSE_VALIDATION)
                    .call().entity(outputType, spec -> spec.useProviderStructuredOutput());
            if (result == null || !outputValidator.validate(result).isEmpty()) {
                throw new ApiException(LlmErrorCode.LLM_INVALID_STRUCTURED_OUTPUT);
            }
            return result;
        }
        catch (ApiException exception) {
            throw exception;
        }
        catch (JacksonException exception) {
            throw new ApiException(LlmErrorCode.LLM_INVALID_STRUCTURED_OUTPUT);
        }
        catch (RuntimeException exception) {
            throw new ApiException(LlmErrorCode.LLM_UPSTREAM_ERROR);
        }
    }

    public ChatResponse call(Prompt prompt) {
        return call(prompt, List.of(), Map.of());
    }

    public ChatResponse call(Prompt prompt, List<ToolCallback> tools, Map<String, Object> context) {
        Assert.notNull(prompt, "prompt must not be null");
        Assert.notEmpty(prompt.getInstructions(), "prompt must contain messages");
        var client = requireClient();
        ChatResponse response;
        try {
            response = client.prompt(prompt).toolCallbacks(List.copyOf(tools))
                    .toolContext(Map.copyOf(context)).call().chatResponse();
        }
        catch (ApiException exception) {
            throw exception;
        }
        catch (RuntimeException exception) {
            // Provider exceptions can contain credentials, prompts or response bodies.
            throw new ApiException(LlmErrorCode.LLM_UPSTREAM_ERROR);
        }
        validateResponse(response);
        return response;
    }

    private ChatClient requireClient() {
        var client = chatClients.getIfAvailable();
        if (client == null) throw new ApiException(LlmErrorCode.LLM_UNAVAILABLE);
        return client;
    }

    private static void validateResponse(ChatResponse response) {
        if (response == null || response.getResults().isEmpty()) {
            throw new ApiException(LlmErrorCode.LLM_INVALID_RESPONSE);
        }
        if (response.getResults().stream().anyMatch(result -> ToolCallLimitExceededException.FINISH_REASON
                .equals(result.getMetadata().getFinishReason()))) {
            throw new ApiException(LlmErrorCode.LLM_TOOL_LIMIT);
        }
    }

    private static final class StructuredResponseValidation implements CallAdvisor {
        @Override
        public String getName() { return "Structured response validation"; }

        @Override
        public int getOrder() { return Ordered.HIGHEST_PRECEDENCE + 50; }

        @Override
        public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
            var result = chain.nextCall(request);
            var response = result.chatResponse();
            validateResponse(response);
            var generation = response.getResult();
            var refusal = generation.getOutput().getMetadata().get("refusal");
            var text = generation.getOutput().getText();
            if (response.getResults().size() != 1 || generation.getOutput().hasToolCalls()
                    || !"stop".equalsIgnoreCase(generation.getMetadata().getFinishReason())
                    || (refusal instanceof String value && !value.isBlank())
                    || text == null || text.isBlank()) {
                throw new ApiException(LlmErrorCode.LLM_INVALID_STRUCTURED_OUTPUT);
            }
            return result;
        }
    }
}
