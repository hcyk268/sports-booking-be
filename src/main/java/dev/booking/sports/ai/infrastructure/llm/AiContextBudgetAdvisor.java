package dev.booking.sports.ai.infrastructure.llm;

import java.util.List;

import org.springframework.ai.chat.client.ChatClientAttributes;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.StructuredOutputChatOptions;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.core.Ordered;

import dev.booking.sports.ai.application.context.AiTokenBudget;
import dev.booking.sports.shared.exception.ApiException;

/** Runs inside the tool loop, immediately before each upstream request, including streaming requests. */
public final class AiContextBudgetAdvisor implements BaseAdvisor {

    private final AiTokenBudget budget;

    public AiContextBudgetAdvisor(AiTokenBudget budget) { this.budget = budget; }

    @Override
    public int getOrder() { return Ordered.LOWEST_PRECEDENCE - 1000; }

    @Override
    public ChatClientRequest before(ChatClientRequest request, AdvisorChain chain) {
        var options = request.prompt().getOptions();
        Integer maxTokens = options == null ? null : options.getMaxTokens();
        Integer maxCompletionTokens = options instanceof OpenAiChatOptions openAi ? openAi.getMaxCompletionTokens() : null;
        int reserve = budget.properties().outputReserve();
        if ((maxTokens != null && (maxTokens <= 0 || maxTokens > reserve))
                || (maxCompletionTokens != null && (maxCompletionTokens <= 0 || maxCompletionTokens > reserve))) {
            throw new ApiException(LlmErrorCode.LLM_CONTEXT_LIMIT);
        }
        if (maxTokens == null && maxCompletionTokens == null) {
            ChatOptions.Builder<?> builder = options == null ? OpenAiChatOptions.builder() : options.mutate();
            options = builder.maxTokens(reserve).build();
        }
        var tools = options instanceof ToolCallingChatOptions toolOptions ? toolOptions.getToolCallbacks() : List.<org.springframework.ai.tool.ToolCallback>of();
        var schema = request.context().get(ChatClientAttributes.STRUCTURED_OUTPUT_SCHEMA.getKey());
        String outputSchema = schema instanceof String text ? text
                : options instanceof StructuredOutputChatOptions structured ? structured.getOutputSchema() : null;
        var estimate = budget.estimate(request.prompt().getInstructions(), tools == null ? List.of() : tools, outputSchema);
        if (estimate.totalInputTokens() > budget.properties().inputBudget()) {
            throw new ApiException(LlmErrorCode.LLM_CONTEXT_LIMIT);
        }
        return request.mutate().prompt(new Prompt(request.prompt().getInstructions(), options)).build();
    }

    @Override
    public ChatClientResponse after(ChatClientResponse response, AdvisorChain chain) { return response; }
}
