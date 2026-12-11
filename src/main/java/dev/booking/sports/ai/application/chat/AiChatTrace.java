package dev.booking.sports.ai.application.chat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatResponse;
import dev.booking.sports.shared.exception.ApiException;
import dev.booking.sports.ai.api.dto.AiChatEvent;

/** One instance per run; no thread-local or mutable conversation data on shared model beans. */
public final class AiChatTrace {
    public static final String KEY = "aiChatTrace";
    private final AiChatRunContext scope;
    private final AiChatStore store;
    private final Consumer<AiChatEvent> events;
    private final LinkedHashMap<String, AssistantMessage.ToolCall> pending = new LinkedHashMap<>();
    private final HashSet<String> seen = new HashSet<>();

    public AiChatTrace(AiChatRunContext scope, AiChatStore store) { this(scope, store, event -> { }); }

    public AiChatTrace(AiChatRunContext scope, AiChatStore store, Consumer<AiChatEvent> events) {
        this.scope = scope; this.store = store; this.events = events;
    }

    public synchronized void assistant(ChatResponse response) {
        if (response == null || response.getResults().isEmpty()) return;
        require(response.getResults().size() == 1);
        var assistant = response.getResult().getOutput();
        if (!assistant.hasToolCalls()) return; // The final reply is saved once by complete(), after validation.
        require(pending.isEmpty());
        for (var call : assistant.getToolCalls()) {
            require(call.id() != null && !call.id().isBlank() && call.name() != null && !call.name().isBlank()
                    && call.arguments() != null && seen.add(call.id()));
            pending.put(call.id(), call);
        }
        store.appendToolCalls(scope, assistant);
        for (var call : assistant.getToolCalls()) {
            events.accept(AiChatEvent.tool("tool.requested", scope, call.id(), call.name()));
        }
    }

    public synchronized void results(List<Message> instructions) {
        if (pending.isEmpty()) return;
        int lastCall = -1;
        for (int index = instructions.size() - 1; index >= 0; index--) {
            if (instructions.get(index) instanceof AssistantMessage assistant && assistant.hasToolCalls()) {
                lastCall = index;
                break;
            }
        }
        require(lastCall >= 0);
        var results = new ArrayList<ToolResponseMessage.ToolResponse>();
        var received = new HashSet<String>();
        for (int index = lastCall + 1; index < instructions.size(); index++) {
            if (instructions.get(index) instanceof ToolResponseMessage message) {
                for (var result : message.getResponses()) {
                    var call = pending.get(result.id());
                    require(call != null && received.add(result.id()));
                    results.add(new ToolResponseMessage.ToolResponse(call.id(), call.name(), result.responseData()));
                }
            }
        }
        require(received.equals(pending.keySet()));
        store.appendToolResults(scope, results);
        for (var result : results) {
            events.accept(AiChatEvent.tool("tool.completed", scope, result.id(), result.name()));
        }
        pending.clear();
    }

    public synchronized void requireComplete() { require(pending.isEmpty()); }

    private static void require(boolean condition) {
        if (!condition) throw new ApiException(AiChatErrorCode.AI_CHAT_TRACE_INVALID);
    }
}
