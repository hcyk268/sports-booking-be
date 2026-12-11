package dev.booking.sports.ai.application.context;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.util.JacksonUtils;
import org.springframework.ai.util.json.schema.JsonSchemaGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

import dev.booking.sports.ai.application.chat.AiChatRunContext;
import dev.booking.sports.ai.application.chat.AiChatStore;
import dev.booking.sports.ai.domain.conversation.AiMessage;
import dev.booking.sports.ai.infrastructure.llm.LlmClient;
import dev.booking.sports.ai.infrastructure.llm.LlmErrorCode;
import dev.booking.sports.shared.exception.ApiException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Incremental compaction of complete historical turns; no tools, original-message deletion or model-selected boundary. */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class AiConversationSummarizer {
    private static final int MAX_ROUNDS = 4;
    private static final String OUTPUT_SCHEMA = JsonSchemaGenerator.generateForType(Summary.class);
    private final AiChatStore store;
    private final AiContextBuilder builder;
    private final AiTokenBudget budget;
    private final TokenCountEstimator estimator;
    private final LlmClient llm;
    private final String instructions;

    public AiConversationSummarizer(AiChatStore store, AiContextBuilder builder, AiTokenBudget budget,
            TokenCountEstimator estimator, LlmClient llm,
            @Value("classpath:prompts/ai/conversation-summary-system.txt") Resource prompt) throws IOException {
        this.store = store; this.builder = builder; this.budget = budget; this.estimator = estimator; this.llm = llm;
        this.instructions = prompt.getContentAsString(StandardCharsets.UTF_8);
        Assert.hasText(instructions, "Conversation summary instructions are required");
    }

    public AiContextBuilder.Context buildContext(AiChatRunContext scope, String message, List<ToolCallback> tools) {
        for (int round = 0; ; round++) {
            var input = store.load(scope);
            AiContextBuilder.Context context = null;
            try {
                context = builder.build(input.conversation(), input.snapshot(), input.history(), message, tools);
                if (!context.compactionRecommended()) return context;
            }
            catch (ApiException error) {
                if (error.getErrorCode() != LlmErrorCode.LLM_CONTEXT_COMPACTION_REQUIRED) throw error;
            }
            // A soft threshold may remain exceeded by the system/tools/current input alone.
            if (round == MAX_ROUNDS || !compact(scope, context == null)) {
                if (context != null) return context;
                throw new ApiException(LlmErrorCode.LLM_CONTEXT_COMPACTION_REQUIRED);
            }
        }
    }

    private boolean compact(AiChatRunContext scope, boolean required) {
        var input = store.loadForSummary(scope);
        var history = input.history();
        var ends = completeTurnEnds(history);
        if (ends.isEmpty()) return false;
        // Prefer preserving the last complete turn verbatim. If it alone cannot fit, it can also be compacted.
        if (!required && ends.size() == 1) return false;
        int candidateCount = ends.size() > 1 ? ends.size() - 1 : ends.size();
        String previous = input.snapshot() == null ? "" : input.snapshot().getSummary();
        List<AiMessage> selected = List.of();
        Prompt selectedPrompt = null;
        for (int index = 0; index < candidateCount; index++) {
            var candidate = history.subList(0, ends.get(index));
            var prompt = prompt(previous, candidate);
            if (budget.estimate(prompt.getInstructions(), List.of(), OUTPUT_SCHEMA).totalInputTokens()
                    > budget.properties().inputBudget()) break;
            selected = candidate;
            selectedPrompt = prompt;
        }
        if (selectedPrompt == null) return false; // Never truncate an oversized turn/tool exchange to make it fit.
        AiHistoryMapper.map(selected); // Validate complete turns and matching tool-call/result pairs before summarizing.
        var output = llm.callStructured(selectedPrompt, Summary.class);
        String summary = output.summary().strip();
        int tokens = estimator.estimate(summary);
        if (tokens > summaryTokenLimit()
                || tokens >= estimator.estimate(previous) + estimator.estimate(serialize(selected))) {
            throw new ApiException(LlmErrorCode.LLM_INVALID_STRUCTURED_OUTPUT);
        }
        store.saveSummary(scope, input.snapshot(), selected.getLast().getSequenceNumber(), summary, tokens);
        return true;
    }

    private Prompt prompt(String previous, List<AiMessage> history) {
        var data = new SummaryInput(previous, summaryTokenLimit(), rows(history));
        return new Prompt(List.of(new SystemMessage(instructions),
                new UserMessage(JacksonUtils.getDefaultJsonMapper().writeValueAsString(data))));
    }

    private int summaryTokenLimit() {
        return Math.min(budget.properties().outputReserve(), Math.max(1, budget.properties().inputBudget() / 4));
    }

    private static String serialize(List<AiMessage> history) {
        return JacksonUtils.getDefaultJsonMapper().writeValueAsString(rows(history));
    }

    private static List<SummaryMessage> rows(List<AiMessage> history) {
        return history.stream().map(row -> new SummaryMessage(row.getRole().name(), row.getContent(),
                row.getToolCallId(), row.getMetadata().get("toolCalls"), row.getCreatedAt())).toList();
    }

    private static List<Integer> completeTurnEnds(List<AiMessage> history) {
        var ends = new ArrayList<Integer>();
        for (int index = 0; index < history.size(); index++) {
            var row = history.get(index);
            boolean lastInRun = index + 1 == history.size() || !row.getRunId().equals(history.get(index + 1).getRunId());
            if (lastInRun && row.getRole() == AiMessage.Role.ASSISTANT
                    && (row.getMetadata().get("toolCalls") == null || List.of().equals(row.getMetadata().get("toolCalls")))) {
                ends.add(index + 1);
            }
        }
        return ends;
    }

    public record Summary(@NotBlank @Size(max = 16000) String summary) { }
    private record SummaryInput(String previousSummary, int targetTokens, List<SummaryMessage> history) { }
    private record SummaryMessage(String role, String content, String toolCallId, Object toolCalls, Instant createdAt) { }
}
