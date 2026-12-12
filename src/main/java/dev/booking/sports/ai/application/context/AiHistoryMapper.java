package dev.booking.sports.ai.application.context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.util.JacksonUtils;

import dev.booking.sports.ai.domain.conversation.AiMessage;
import dev.booking.sports.ai.infrastructure.llm.LlmErrorCode;
import dev.booking.sports.shared.exception.ApiException;

/** Replays complete turns, preserving tool-call IDs and refusing orphan or unresolved results. */
final class AiHistoryMapper {
    private AiHistoryMapper() { }

    static List<Message> map(List<AiMessage> history) {
        var result = new ArrayList<Message>();
        var pending = new HashMap<String, AssistantMessage.ToolCall>();
        var usedCallIds = new HashSet<String>();
        var seenRuns = new HashSet<UUID>();
        UUID runId = null;
        boolean finished = false;
        long previousSequence = 0;
        try {
            for (var row : history) {
                require(row.getSequenceNumber() > previousSequence);
                previousSequence = row.getSequenceNumber();
                if (row.getRole() == AiMessage.Role.USER) {
                    require(pending.isEmpty() && (runId == null || finished) && seenRuns.add(row.getRunId()));
                    runId = row.getRunId();
                    finished = false;
                    usedCallIds.clear();
                    result.add(new UserMessage(row.getContent()));
                    continue;
                }
                require(runId != null && runId.equals(row.getRunId()));
                if (row.getRole() == AiMessage.Role.ASSISTANT) {
                    require(pending.isEmpty());
                    var calls = calls(row.getMetadata());
                    for (var call : calls) {
                        require(usedCallIds.add(call.id()));
                        pending.put(call.id(), call);
                    }
                    finished = calls.isEmpty();
                    require(!finished || row.getContent() != null && !row.getContent().isBlank());
                    result.add(AssistantMessage.builder().content(row.getContent() == null ? "" : row.getContent())
                            .toolCalls(calls).build());
                }
                else {
                    var call = pending.remove(row.getToolCallId());
                    require(call != null);
                    result.add(ToolResponseMessage.builder().responses(List.of(new ToolResponseMessage.ToolResponse(
                            call.id(), call.name(), row.getContent()))).build());
                    finished = false;
                }
            }
            require(history.isEmpty() || pending.isEmpty() && finished);
            return List.copyOf(result);
        }
        catch (RuntimeException exception) {
            throw new ApiException(LlmErrorCode.LLM_INVALID_CONTEXT);
        }
    }

    private static List<AssistantMessage.ToolCall> calls(Map<String, Object> metadata) {
        var value = metadata.get("toolCalls");
        if (value == null) return List.of();
        require(value instanceof List<?>);
        var json = JacksonUtils.getDefaultJsonMapper();
        List<AssistantMessage.ToolCall> stored = json.convertValue(value,
                json.getTypeFactory().constructCollectionType(List.class, AssistantMessage.ToolCall.class));
        return stored.stream().map(call -> {
            require(call != null && call.id() != null && !call.id().isBlank()
                    && call.name() != null && !call.name().isBlank() && call.arguments() != null
                    && (call.type() == null || call.type().equals("function")));
            return new AssistantMessage.ToolCall(call.id(), "function", call.name(), call.arguments());
        }).toList();
    }

    private static void require(boolean condition) {
        if (!condition) throw new ApiException(LlmErrorCode.LLM_INVALID_CONTEXT);
    }
}
