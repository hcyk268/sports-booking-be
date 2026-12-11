package dev.booking.sports.ai.domain.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import dev.booking.sports.ai.domain.action.AiAction;
import dev.booking.sports.ai.domain.conversation.AiChatRun;
import dev.booking.sports.ai.domain.conversation.AiContextSnapshot;
import dev.booking.sports.ai.domain.conversation.AiConversation;
import dev.booking.sports.ai.domain.conversation.AiMessage;
import dev.booking.sports.support.BaseIntegrationTest;
import dev.booking.sports.support.IntegrationTest;
import jakarta.persistence.EntityManager;

@IntegrationTest
@Transactional
class AiConversationPersistenceIntegrationTest extends BaseIntegrationTest {
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final String HASH = "a".repeat(64);

    @Autowired private AiConversationRepository conversations;
    @Autowired private AiChatRunRepository runs;
    @Autowired private AiMessageRepository messages;
    @Autowired private AiContextSnapshotRepository snapshots;
    @Autowired private AiActionRepository actions;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void roundTripsMultipleRunsOrderedHistoryStateSummaryAndActionProposals() {
        var owner = user();
        var conversation = conversations.saveAndFlush(AiConversation.open(owner));
        var state = new LinkedHashMap<String, Object>();
        state.put("sportCode", "BADMINTON");
        state.put("selectedCourtId", null);
        state.put("displayedCourtIds", List.of("court-a", "court-b"));
        conversation.replaceState(state);

        var clientMessageId = UUID.randomUUID();
        var first = runs.saveAndFlush(AiChatRun.pending(conversation, clientMessageId, HASH));
        messages.save(AiMessage.user(first, conversation.reserveMessageSequence(), "Tìm sân cầu lông"));
        first.start(NOW);
        runs.saveAndFlush(first);
        messages.save(AiMessage.assistant(first, conversation.reserveMessageSequence(), null,
                Map.of("toolCalls", List.of(Map.of("id", "call-1", "name", "searchCourts", "arguments", "{}")))));
        messages.save(AiMessage.tool(first, conversation.reserveMessageSequence(), "call-1", "{\"success\":true}"));
        messages.save(AiMessage.assistant(first, conversation.reserveMessageSequence(), "Đã tìm thấy sân", Map.of()));

        var action = AiAction.prepare(owner, AiAction.Type.CREATE_BOOKING, "{\"schemaVersion\":2}", NOW, NOW.plusSeconds(300));
        action.linkToRun(first);
        actions.saveAndFlush(action);
        first.complete(NOW.plusSeconds(1));
        runs.saveAndFlush(first);
        var snapshot = snapshots.saveAndFlush(AiContextSnapshot.create(conversation.getId(),
                "Người dùng đang tìm sân cầu lông", 4, 20));

        var second = runs.saveAndFlush(AiChatRun.pending(conversation, UUID.randomUUID(), "b".repeat(64)));
        messages.save(AiMessage.user(second, conversation.reserveMessageSequence(), "Chọn sân thứ hai"));
        conversations.saveAndFlush(conversation);
        entityManager.clear();

        var loaded = conversations.findByIdAndOwnerId(conversation.getId(), owner).orElseThrow();
        assertThat(loaded.getState()).containsEntry("sportCode", "BADMINTON").containsEntry("selectedCourtId", null);
        assertThat(loaded.getState().get("displayedCourtIds")).isEqualTo(List.of("court-a", "court-b"));
        assertThat(loaded.getLastMessageSequence()).isEqualTo(5);
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isNotNull();

        var history = messages.findByRunIdOrderBySequenceNumberAsc(first.getId());
        assertThat(history).extracting(AiMessage::getRole)
                .containsExactly(AiMessage.Role.USER, AiMessage.Role.ASSISTANT, AiMessage.Role.TOOL, AiMessage.Role.ASSISTANT);
        assertThat(history.get(1).getMetadata()).containsKey("toolCalls");
        assertThat(history.get(2).getToolCallId()).isEqualTo("call-1");
        assertThat(history.get(3).getContent()).isEqualTo("Đã tìm thấy sân");
        assertThat(messages.findByConversationIdOrderBySequenceNumberDesc(loaded.getId(), PageRequest.of(0, 2)))
                .extracting(AiMessage::getSequenceNumber).containsExactly(5L, 4L);
        var tail = messages.findByConversationIdAndSequenceNumberGreaterThanOrderBySequenceNumberAsc(
                loaded.getId(), snapshot.getCoveredThroughSequence(), PageRequest.of(0, 20));
        assertThat(tail).extracting(AiMessage::getContent).containsExactly("Chọn sân thứ hai");
        assertThat(snapshots.findByConversationId(loaded.getId()).orElseThrow().getSummary())
                .isEqualTo("Người dùng đang tìm sân cầu lông");
        assertThat(runs.findByConversationIdAndClientMessageId(loaded.getId(), clientMessageId).orElseThrow().getId())
                .isEqualTo(first.getId());
        assertThat(runs.findById(first.getId()).orElseThrow().getStatus()).isEqualTo(AiChatRun.Status.COMPLETED);
        assertThat(runs.findByConversationIdAndStatusIn(loaded.getId(), List.of(AiChatRun.Status.PENDING, AiChatRun.Status.RUNNING))
                .orElseThrow().getId()).isEqualTo(second.getId());
        assertThat(actions.findByRunIdAndCustomerIdOrderByCreatedAtAscIdAsc(first.getId(), owner))
                .extracting(AiAction::getId).containsExactly(action.getId());
        assertThat(actions.findById(action.getId()).orElseThrow().getConversationId()).isEqualTo(loaded.getId());
    }

    @Test
    void ownedQueriesNeverReturnAnotherOwnersConversationRunOrProposals() {
        var owner = user();
        var other = user();
        var conversation = conversations.saveAndFlush(AiConversation.open(owner));
        var run = running(conversation);
        var action = AiAction.prepare(owner, AiAction.Type.CANCEL_BOOKING, "{}", NOW, NOW.plusSeconds(300));
        action.linkToRun(run);
        actions.saveAndFlush(action);

        assertThat(conversations.findByIdAndOwnerId(conversation.getId(), other)).isEmpty();
        assertThat(conversations.findOwnedForUpdate(conversation.getId(), other)).isEmpty();
        assertThat(conversations.findOwnedForUpdate(conversation.getId(), owner)).isPresent();
        assertThat(conversations.findByOwnerIdOrderByUpdatedAtDescIdDesc(other, PageRequest.of(0, 10))).isEmpty();
        assertThat(runs.findOwnedById(run.getId(), other)).isEmpty();
        assertThat(runs.findOwnedById(run.getId(), owner)).isPresent();
        assertThat(actions.findByRunIdAndCustomerIdOrderByCreatedAtAscIdAsc(run.getId(), other)).isEmpty();
    }

    @Test
    void databaseEnforcesIdempotencyAndOneActiveRunPerConversation() {
        var conversation = conversations.saveAndFlush(AiConversation.open(user()));
        var clientMessageId = UUID.randomUUID();
        var first = runs.saveAndFlush(AiChatRun.pending(conversation, clientMessageId, HASH));
        first.start(NOW);
        first.complete(NOW.plusSeconds(1));
        runs.saveAndFlush(first);

        assertConstraint("uq_ai_run_client_message", () -> insertPending(conversation.getId(), clientMessageId));
        var next = runs.saveAndFlush(AiChatRun.pending(conversation, UUID.randomUUID(), HASH));
        assertConstraint("uq_ai_run_active", () -> insertPending(conversation.getId(), UUID.randomUUID()));
        next.start(NOW);
        runs.saveAndFlush(next);
        assertConstraint("uq_ai_run_active", () -> insertPending(conversation.getId(), UUID.randomUUID()));

        var otherConversation = conversations.saveAndFlush(AiConversation.open(conversation.getOwnerId()));
        assertThat(runs.saveAndFlush(AiChatRun.pending(otherConversation, clientMessageId, HASH)).getId()).isNotNull();
    }

    @Test
    void databaseRejectsCrossConversationLinksDuplicateHistoryAndForeignActionOwners() {
        var owner = user();
        var other = user();
        var conversation = conversations.saveAndFlush(AiConversation.open(owner));
        var foreignConversation = conversations.saveAndFlush(AiConversation.open(other));
        var run = running(conversation);
        messages.saveAndFlush(AiMessage.user(run, conversation.reserveMessageSequence(), "Tìm sân"));

        assertConstraint("fk_ai_message_run", () -> insertMessage(foreignConversation.getId(), run.getId(), 1, "ASSISTANT"));
        assertConstraint("uq_ai_message_sequence", () -> insertMessage(conversation.getId(), run.getId(), 1, "ASSISTANT"));
        assertConstraint("uq_ai_message_user_run", () -> insertMessage(conversation.getId(), run.getId(), 2, "USER"));
        assertConstraint("fk_ai_action_owner", () -> jdbc.update("""
                insert into ai_action_proposals (id, customer_id, conversation_id, run_id, action_type, payload, created_at, expires_at)
                values (?, ?, ?, ?, 'CREATE_BOOKING', '{}', current_timestamp, current_timestamp + interval '5 minutes')
                """, UUID.randomUUID(), other, conversation.getId(), run.getId()));
        assertConstraint("ck_ai_action_run_pair", () -> jdbc.update("""
                insert into ai_action_proposals (id, customer_id, run_id, action_type, payload, created_at, expires_at)
                values (?, ?, ?, 'CREATE_BOOKING', '{}', current_timestamp, current_timestamp + interval '5 minutes')
                """, UUID.randomUUID(), owner, run.getId()));
        assertConstraint("fk_ai_snapshot_boundary", () -> jdbc.update("""
                insert into ai_context_snapshots (id, conversation_id, summary, covered_through_sequence, estimated_tokens)
                values (?, ?, 'Summary', 1, 10)
                """, UUID.randomUUID(), foreignConversation.getId()));
    }

    @Test
    void concurrentStateVersionsCannotOverwriteEachOther() {
        var conversation = conversations.saveAndFlush(AiConversation.open(user()));
        entityManager.detach(conversation);
        var stale = conversations.findById(conversation.getId()).orElseThrow();
        entityManager.detach(stale);
        conversation.replaceState(Map.of("city", "HCM"));
        conversations.saveAndFlush(conversation);
        stale.replaceState(Map.of("city", "Hanoi"));
        assertThatThrownBy(() -> conversations.saveAndFlush(stale))
                .isInstanceOf(OptimisticLockingFailureException.class);
    }

    @Test
    void concurrentSummaryVersionsCannotReplaceTheLatestSummary() {
        var conversation = conversations.saveAndFlush(AiConversation.open(user()));
        var run = running(conversation);
        messages.saveAndFlush(AiMessage.user(run, conversation.reserveMessageSequence(), "Tìm sân"));
        messages.saveAndFlush(AiMessage.assistant(run, conversation.reserveMessageSequence(), "Cần chọn ngày", Map.of()));
        var snapshot = snapshots.saveAndFlush(AiContextSnapshot.create(conversation.getId(), "Original", 1, 10));
        entityManager.detach(snapshot);
        var stale = snapshots.findById(snapshot.getId()).orElseThrow();
        entityManager.detach(stale);
        snapshot.replace("Newer", 2, 15);
        snapshots.saveAndFlush(snapshot);
        stale.replace("Stale", 1, 10);
        assertThatThrownBy(() -> snapshots.saveAndFlush(stale))
                .isInstanceOf(OptimisticLockingFailureException.class);
    }

    @ParameterizedTest
    @EnumSource(value = AiChatRun.Status.class, names = {"COMPLETED", "FAILED", "CANCELLED"})
    void persistsTerminalRunStatusAndDoesNotAllowRestart(AiChatRun.Status target) {
        var conversation = conversations.saveAndFlush(AiConversation.open(user()));
        var run = running(conversation);
        switch (target) {
            case COMPLETED -> run.complete(NOW.plusSeconds(1));
            case FAILED -> run.fail("LLM_UPSTREAM_ERROR", NOW.plusSeconds(1));
            case CANCELLED -> run.cancel(NOW.plusSeconds(1));
            default -> throw new AssertionError(target);
        }
        runs.saveAndFlush(run);
        entityManager.clear();
        var loaded = runs.findById(run.getId()).orElseThrow();
        assertThat(loaded.getStatus()).isEqualTo(target);
        assertThat(loaded.getFinishedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(loaded.getErrorCode()).isEqualTo(target == AiChatRun.Status.FAILED ? "LLM_UPSTREAM_ERROR" : null);
        assertThatThrownBy(() -> loaded.start(NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsInvalidTransitionsAndBackwardSummaryBoundaries() {
        var conversation = conversations.saveAndFlush(AiConversation.open(user()));
        var run = runs.saveAndFlush(AiChatRun.pending(conversation, UUID.randomUUID(), HASH));
        assertThatThrownBy(() -> run.complete(NOW)).isInstanceOf(IllegalStateException.class);
        run.start(NOW);
        assertThatThrownBy(() -> run.start(NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> run.complete(NOW.minusSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> run.fail("raw provider response", NOW)).isInstanceOf(IllegalArgumentException.class);
        var snapshot = AiContextSnapshot.create(conversation.getId(), "Latest", 2, 10);
        assertThatThrownBy(() -> snapshot.replace("Older", 1, 10)).isInstanceOf(IllegalArgumentException.class);
    }

    private AiChatRun running(AiConversation conversation) {
        var run = runs.saveAndFlush(AiChatRun.pending(conversation, UUID.randomUUID(), HASH));
        run.start(NOW);
        return runs.saveAndFlush(run);
    }

    private UUID user() {
        var id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, full_name) values (?, ?, ?, ?)",
                id, id + "@ai.test", "test-only", "AI persistence test");
        return id;
    }

    private void insertPending(UUID conversationId, UUID clientMessageId) {
        jdbc.update("""
                insert into ai_chat_runs (id, conversation_id, client_message_id, request_hash, status)
                values (?, ?, ?, ?, 'PENDING')
                """, UUID.randomUUID(), conversationId, clientMessageId, HASH);
    }

    private void insertMessage(UUID conversationId, UUID runId, long sequence, String role) {
        jdbc.update("""
                insert into ai_messages (id, conversation_id, run_id, sequence_number, role, content)
                values (?, ?, ?, ?, ?, 'Message')
                """, UUID.randomUUID(), conversationId, runId, sequence, role);
    }

    /** Roll back just the deliberately invalid SQL so the enclosing fixture transaction remains usable. */
    private void assertConstraint(String constraint, Runnable write) {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            var savepoint = connection.setSavepoint();
            try {
                assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class)
                        .hasStackTraceContaining(constraint);
            }
            finally {
                connection.rollback(savepoint);
                connection.releaseSavepoint(savepoint);
            }
            return null;
        });
    }
}
