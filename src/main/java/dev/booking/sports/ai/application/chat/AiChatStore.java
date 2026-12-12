package dev.booking.sports.ai.application.chat;

import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import dev.booking.sports.ai.api.dto.*;
import dev.booking.sports.ai.application.actions.AiActionCodec;
import dev.booking.sports.ai.config.AiContextProperties;
import dev.booking.sports.ai.domain.conversation.*;
import dev.booking.sports.ai.domain.repository.*;
import dev.booking.sports.shared.exception.ApiException;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;

/** Short, committed database operations. No model call belongs in this service. */
@Service
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class AiChatStore {
    private final AiConversationRepository conversations;
    private final AiChatRunRepository runs;
    private final AiMessageRepository messages;
    private final AiContextSnapshotRepository snapshots;
    private final AiActionRepository actions;
    private final AiActionCodec codec;
    private final AiContextProperties contextProperties;
    private final Clock clock;

    public AiChatStore(AiConversationRepository conversations, AiChatRunRepository runs, AiMessageRepository messages,
            AiContextSnapshotRepository snapshots, AiActionRepository actions, AiActionCodec codec,
            AiContextProperties contextProperties, @Qualifier("aiActionClock") Clock clock) {
        this.conversations = conversations; this.runs = runs; this.messages = messages; this.snapshots = snapshots;
        this.actions = actions; this.codec = codec; this.contextProperties = contextProperties; this.clock = clock;
    }

    public Started begin(AiChatRequest request, UUID ownerId, String hash) {
        UUID conversationId = request.conversationId();
        if (conversationId == null) {
            conversationId = conversations.findByOwnerIdAndInitialClientMessageId(ownerId, request.clientMessageId())
                    .orElseGet(() -> conversations.saveAndFlush(AiConversation.open(ownerId, request.clientMessageId()))).getId();
        }
        var conversation = conversations.findOwnedForUpdate(conversationId, ownerId)
                .orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_NOT_FOUND));
        var existing = runs.findByConversationIdAndClientMessageId(conversationId, request.clientMessageId());
        if (existing.isPresent()) {
            if (!existing.get().getRequestHash().equals(hash)) throw new ApiException(AiChatErrorCode.AI_CHAT_REQUEST_CONFLICT);
            return new Started(new AiChatRunContext(conversationId, existing.get().getId(), ownerId), false);
        }
        if (runs.findByConversationIdAndStatusIn(conversationId,
                List.of(AiChatRun.Status.PENDING, AiChatRun.Status.RUNNING)).isPresent()) {
            throw new ApiException(AiChatErrorCode.AI_CHAT_BUSY);
        }
        checkDailyLimit(ownerId);
        var run = AiChatRun.pending(conversation, request.clientMessageId(), hash);
        run.start(clock.instant());
        runs.saveAndFlush(run);
        messages.save(AiMessage.user(run, conversation.reserveMessageSequence(), request.message()));
        return new Started(new AiChatRunContext(conversationId, run.getId(), ownerId), true);
    }

    private void checkDailyLimit(UUID ownerId) {
        // Serialize admissions across this user's conversations until this short transaction commits.
        runs.lockDailyLimit(ownerId);
        var zone = ZoneId.of("Asia/Ho_Chi_Minh");
        var today = clock.instant().atZone(zone).toLocalDate();
        var start = today.atStartOfDay(zone).toInstant();
        var end = today.plusDays(1).atStartOfDay(zone).toInstant();
        long used = runs.countDailyMessages(ownerId, start, end);
        if (used >= 20) throw new ApiException(AiChatErrorCode.AI_CHAT_DAILY_LIMIT_EXCEEDED);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Input load(AiChatRunContext scope) {
        return load(scope, contextProperties.maxHistoryMessages() + 1);
    }

    /** A separate bounded batch lets compaction read whole turns even with a very small replay row limit. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Input loadForSummary(AiChatRunContext scope) {
        return load(scope, 1001);
    }

    private Input load(AiChatRunContext scope, int limit) {
        var conversation = conversations.findByIdAndOwnerId(scope.conversationId(), scope.ownerId())
                .orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_NOT_FOUND));
        ownedRun(scope).requireRunning();
        var snapshot = snapshots.findByConversationId(scope.conversationId()).orElse(null);
        long covered = snapshot == null ? 0 : snapshot.getCoveredThroughSequence();
        var history = messages.findHistory(scope.conversationId(), covered, AiChatRun.Status.COMPLETED,
                PageRequest.of(0, limit)).getContent();
        return new Input(conversation, snapshot, List.copyOf(history));
    }

    public void saveSummary(AiChatRunContext scope, AiContextSnapshot expected, long throughSequence,
            String summary, int estimatedTokens) {
        lock(scope);
        ownedRun(scope).requireRunning();
        var current = snapshots.findByConversationId(scope.conversationId()).orElse(null);
        if (current == null ? expected != null : expected == null
                || !Objects.equals(current.getId(), expected.getId())
                || !Objects.equals(current.getVersion(), expected.getVersion())
                || current.getCoveredThroughSequence() != expected.getCoveredThroughSequence()) {
            throw new ApiException(AiChatErrorCode.AI_CHAT_SUMMARY_CONFLICT);
        }
        long covered = current == null ? 0 : current.getCoveredThroughSequence();
        var boundary = messages.findByConversationIdAndSequenceNumber(scope.conversationId(), throughSequence)
                .orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_TRACE_INVALID));
        var boundaryRun = runs.findOwnedById(boundary.getRunId(), scope.ownerId())
                .orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_NOT_FOUND));
        var last = messages.findFirstByRunIdOrderBySequenceNumberDesc(boundary.getRunId()).orElseThrow();
        if (throughSequence <= covered || boundaryRun.getStatus() != AiChatRun.Status.COMPLETED
                || boundary.getRole() != AiMessage.Role.ASSISTANT || last.getSequenceNumber() != throughSequence) {
            throw new ApiException(AiChatErrorCode.AI_CHAT_TRACE_INVALID);
        }
        if (current == null) current = AiContextSnapshot.create(scope.conversationId(), summary, throughSequence, estimatedTokens);
        else current.replace(summary, throughSequence, estimatedTokens);
        snapshots.saveAndFlush(current);
    }

    public void appendToolCalls(AiChatRunContext scope, AssistantMessage assistant) {
        var conversation = lock(scope);
        var run = ownedRun(scope);
        run.requireRunning();
        messages.save(AiMessage.assistant(run, conversation.reserveMessageSequence(), assistant.getText(),
                Map.of("toolCalls", assistant.getToolCalls())));
    }

    public void appendToolResults(AiChatRunContext scope, List<ToolResponseMessage.ToolResponse> results) {
        var conversation = lock(scope);
        var run = ownedRun(scope);
        run.requireRunning();
        for (var result : results) {
            messages.save(AiMessage.tool(run, conversation.reserveMessageSequence(), result.id(), result.responseData()));
        }
    }

    public AiChatResponse complete(AiChatRunContext scope, String reply) {
        var conversation = lock(scope);
        var run = ownedRun(scope);
        run.requireRunning();
        messages.save(AiMessage.assistant(run, conversation.reserveMessageSequence(), reply, Map.of()));
        updateProposalState(conversation, scope);
        run.complete(clock.instant());
        return response(run, scope.ownerId());
    }

    public AiChatResponse fail(AiChatRunContext scope, String errorCode) {
        var conversation = lock(scope);
        var run = ownedRun(scope);
        if (run.getStatus() == AiChatRun.Status.RUNNING || run.getStatus() == AiChatRun.Status.PENDING) {
            updateProposalState(conversation, scope);
            run.fail(errorCode, clock.instant());
        }
        return response(run, scope.ownerId());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public AiChatResponse read(AiChatRunContext scope) { return response(ownedRun(scope), scope.ownerId()); }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public AiChatResponse readOwned(UUID runId, UUID ownerId) {
        var run = runs.findOwnedById(runId, ownerId).orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_NOT_FOUND));
        return response(run, ownerId);
    }

    private AiConversation lock(AiChatRunContext scope) {
        return conversations.findOwnedForUpdate(scope.conversationId(), scope.ownerId())
                .orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_NOT_FOUND));
    }

    private AiChatRun ownedRun(AiChatRunContext scope) {
        return runs.findOwnedById(scope.runId(), scope.ownerId())
                .filter(run -> run.getConversationId().equals(scope.conversationId()))
                .orElseThrow(() -> new ApiException(AiChatErrorCode.AI_CHAT_NOT_FOUND));
    }

    private void updateProposalState(AiConversation conversation, AiChatRunContext scope) {
        var proposals = actions.findByRunIdAndCustomerIdOrderByCreatedAtAscIdAsc(scope.runId(), scope.ownerId());
        if (!proposals.isEmpty()) {
            var state = new LinkedHashMap<>(conversation.getState());
            state.put("pendingActionIds", proposals.stream()
                    .filter(action -> action.getStatus() == dev.booking.sports.ai.domain.action.AiAction.Status.PENDING_CONFIRMATION
                            && !action.expired(clock.instant()))
                    .map(action -> action.getId().toString()).toList());
            conversation.replaceState(state);
        }
    }

    private AiChatResponse response(AiChatRun run, UUID ownerId) {
        String reply = null;
        if (run.getStatus() == AiChatRun.Status.COMPLETED) {
            reply = messages.findByRunIdOrderBySequenceNumberAsc(run.getId()).stream()
                    .filter(message -> message.getRole() == AiMessage.Role.ASSISTANT)
                    .reduce((first, last) -> last).map(AiMessage::getContent).orElse(null);
        }
        List<AiActionResponse<?>> proposals = new ArrayList<>();
        actions.findByRunIdAndCustomerIdOrderByCreatedAtAscIdAsc(run.getId(), ownerId)
                .forEach(action -> proposals.add(codec.response(action)));
        return new AiChatResponse(run.getConversationId(), run.getClientMessageId(), run.getId(),
                run.getStatus(), reply, proposals, run.getErrorCode());
    }

    public record Started(AiChatRunContext scope, boolean execute) { }
    public record Input(AiConversation conversation, AiContextSnapshot snapshot, List<AiMessage> history) { }
}
