package dev.booking.sports.ai.application.context;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.MediaContent;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

import dev.booking.sports.ai.application.AiSystemPrompt;
import dev.booking.sports.ai.application.chat.AiChatRunContext;
import dev.booking.sports.ai.application.chat.AiChatStore;
import dev.booking.sports.ai.config.AiContextProperties;
import dev.booking.sports.ai.domain.conversation.*;
import dev.booking.sports.ai.infrastructure.llm.*;
import dev.booking.sports.shared.exception.ApiException;

class AiConversationSummarizerTest {
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private final AiChatStore store = mock(AiChatStore.class);
    private final LlmClient llm = mock(LlmClient.class);
    private final TokenCountEstimator estimator = mock(TokenCountEstimator.class);
    private final AiConversation conversation = AiConversation.open(UUID.randomUUID());
    private final AiChatRunContext scope = new AiChatRunContext(UUID.randomUUID(), UUID.randomUUID(), conversation.getOwnerId());
    private final List<AiMessage> history = new ArrayList<>();
    private AiContextSnapshot snapshot;

    private AiConversationSummarizer summarizer(int window, int threshold, int rows) throws Exception {
        conversation.setId(scope.conversationId());
        when(estimator.estimate(anyString())).thenAnswer(call -> ((String) call.getArgument(0)).length());
        when(estimator.estimate(any(MediaContent.class))).thenAnswer(call -> {
            String text = ((MediaContent) call.getArgument(0)).getText();
            return text == null ? 0 : text.length();
        });
        var properties = new AiContextProperties(window, 256, threshold, rows);
        var budget = new AiTokenBudget(properties, estimator);
        var system = new AiSystemPrompt(new ByteArrayResource("Server policy".getBytes(StandardCharsets.UTF_8)), Clock.fixed(NOW, ZoneOffset.UTC));
        var builder = new AiContextBuilder(system, budget);
        when(store.load(scope)).thenAnswer(ignored -> input(rows + 1));
        when(store.loadForSummary(scope)).thenAnswer(ignored -> input(1001));
        doAnswer(call -> {
            snapshot = AiContextSnapshot.create(scope.conversationId(), call.getArgument(3), call.getArgument(2), call.getArgument(4));
            return null;
        }).when(store).saveSummary(eq(scope), any(), anyLong(), anyString(), anyInt());
        when(llm.callStructured(any(Prompt.class), eq(AiConversationSummarizer.Summary.class)))
                .thenReturn(new AiConversationSummarizer.Summary("Người dùng tìm sân cầu lông."));
        return new AiConversationSummarizer(store, builder, budget, estimator, llm,
                new ClassPathResource("prompts/ai/conversation-summary-system.txt"));
    }

    @Test
    void leavesSmallConversationsUntouched() throws Exception {
        var summarizer = summarizer(10000, 8000, 200);
        turn("Tìm sân", "Đã tìm");
        var context = summarizer.buildContext(scope, "Tin mới", List.of());
        assertThat(context.messages()).hasSize(4);
        verifyNoInteractions(llm);
        assertThat(snapshot).isNull();
    }

    @Test
    void compactsWholeToolTurnAndPreservesTheLatestTurnAndCurrentMessage() throws Exception {
        var summarizer = summarizer(10000, 8000, 4);
        toolTurn();
        turn("Lượt gần nhất", "Cần thêm thông tin");
        var context = summarizer.buildContext(scope, "Tin mới", List.of());
        assertThat(snapshot.getCoveredThroughSequence()).isEqualTo(4);
        assertThat(snapshot.getEstimatedTokens()).isEqualTo(snapshot.getSummary().length());
        assertThat(context.messages()).extracting(message -> message.getText()).anyMatch(text -> text.contains(snapshot.getSummary()))
                .contains("Lượt gần nhất", "Cần thêm thông tin", "Tin mới").doesNotContain("Lượt cũ");
        assertThat(history).hasSize(6);
        var prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(llm).callStructured(prompt.capture(), eq(AiConversationSummarizer.Summary.class));
        assertThat(prompt.getValue().getInstructions()).hasSize(2);
        assertThat(prompt.getValue().getInstructions().get(1).getText()).contains("call-1", "searchCourts", "Hà Nội", "TOOL")
                .doesNotContain("Tin mới", scope.ownerId().toString(), scope.runId().toString());
    }

    @Test
    void incrementallyMergesThePreviousSummaryWithoutReplayingCoveredHistory() throws Exception {
        var summarizer = summarizer(10000, 8000, 2);
        turn("Đã tóm tắt", "Cũ");
        snapshot = AiContextSnapshot.create(scope.conversationId(), "Ngân sách 200k/giờ", 2, 20);
        turn("Thêm yêu cầu", "Đã ghi nhận");
        turn("Gần nhất", "Chờ trả lời");
        summarizer.buildContext(scope, "Tin mới", List.of());
        var prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(llm).callStructured(prompt.capture(), eq(AiConversationSummarizer.Summary.class));
        assertThat(prompt.getValue().getInstructions().get(1).getText()).contains("Ngân sách 200k/giờ", "Thêm yêu cầu")
                .doesNotContain("Đã tóm tắt", "Gần nhất");
        assertThat(snapshot.getCoveredThroughSequence()).isEqualTo(4);
    }

    @Test
    void usesSoftThresholdButDoesNotKeepSummarizingTheSingleRecentTurn() throws Exception {
        var summarizer = summarizer(10000, 900, 200);
        turn("cũ ".repeat(200), "Kết quả");
        turn("mới ".repeat(200), "Gần nhất");
        var context = summarizer.buildContext(scope, "Tin mới", List.of());
        assertThat(snapshot.getCoveredThroughSequence()).isEqualTo(2);
        assertThat(context.compactionRecommended()).isTrue();
        verify(llm, times(1)).callStructured(any(Prompt.class), eq(AiConversationSummarizer.Summary.class));
    }

    @Test
    void canCompactTheOnlyWholeTurnWhenItCannotFitTheReplayRowLimit() throws Exception {
        var summarizer = summarizer(10000, 8000, 1);
        toolTurn();
        var context = summarizer.buildContext(scope, "Tin mới", List.of());
        assertThat(snapshot.getCoveredThroughSequence()).isEqualTo(4);
        assertThat(context.messages()).hasSize(3); // system, summary, current input
    }

    @Test
    void rejectsOversizedSingleTurnsWithoutTruncationOrProviderCall() throws Exception {
        var summarizer = summarizer(4500, 3000, 200);
        turn("private ".repeat(3000), "Kết quả");
        assertCode(() -> summarizer.buildContext(scope, "Hi", List.of()), LlmErrorCode.LLM_CONTEXT_COMPACTION_REQUIRED);
        assertThat(snapshot).isNull();
        verifyNoInteractions(llm);
    }

    @Test
    void boundsCompactionRoundsWhenManyBatchesAreNeeded() throws Exception {
        var summarizer = summarizer(4500, 3000, 1);
        for (int index = 0; index < 20; index++) turn("older ".repeat(170), "Kết quả");
        assertCode(() -> summarizer.buildContext(scope, "Hi", List.of()), LlmErrorCode.LLM_CONTEXT_COMPACTION_REQUIRED);
        verify(llm, times(4)).callStructured(any(Prompt.class), eq(AiConversationSummarizer.Summary.class));
        assertThat(snapshot.getCoveredThroughSequence()).isBetween(8L, 38L);
        assertThat(history).hasSize(40);
    }

    @Test
    void leavesSnapshotUnchangedIfSummaryGenerationFails() throws Exception {
        var summarizer = summarizer(10000, 8000, 2);
        turn("Cũ", "Cũ");
        snapshot = AiContextSnapshot.create(scope.conversationId(), "Trước đó", 2, 8);
        var original = snapshot;
        turn("Bổ sung", "Cũ");
        turn("Mới", "Mới");
        when(llm.callStructured(any(Prompt.class), eq(AiConversationSummarizer.Summary.class)))
                .thenThrow(new ApiException(LlmErrorCode.LLM_UPSTREAM_ERROR));
        assertCode(() -> summarizer.buildContext(scope, "Hi", List.of()), LlmErrorCode.LLM_UPSTREAM_ERROR);
        assertThat(snapshot).isSameAs(original);
        verify(store, never()).saveSummary(any(), any(), anyLong(), anyString(), anyInt());
    }

    @Test
    void refusesSummaryExceedingTheTokenTargetBeforePersisting() throws Exception {
        var summarizer = summarizer(10000, 8000, 2);
        turn("Cũ", "Cũ");
        turn("Mới", "Mới");
        when(llm.callStructured(any(Prompt.class), eq(AiConversationSummarizer.Summary.class)))
                .thenReturn(new AiConversationSummarizer.Summary("x".repeat(257)));
        assertCode(() -> summarizer.buildContext(scope, "Hi", List.of()), LlmErrorCode.LLM_INVALID_STRUCTURED_OUTPUT);
        verify(store, never()).saveSummary(any(), any(), anyLong(), anyString(), anyInt());
    }

    @Test
    void refusesSummaryThatIsLargerThanItsSource() throws Exception {
        var summarizer = summarizer(10000, 8000, 2);
        turn("a", "b");
        turn("c", "d");
        when(llm.callStructured(any(Prompt.class), eq(AiConversationSummarizer.Summary.class)))
                .thenReturn(new AiConversationSummarizer.Summary("x".repeat(256)));
        assertCode(() -> summarizer.buildContext(scope, "Hi", List.of()), LlmErrorCode.LLM_INVALID_STRUCTURED_OUTPUT);
        verify(store, never()).saveSummary(any(), any(), anyLong(), anyString(), anyInt());
    }

    @Test
    void refusesIncompleteToolPairsBeforeSummarizing() throws Exception {
        var summarizer = summarizer(10000, 8000, 1);
        var run = run();
        history.add(AiMessage.user(run, 1, "Hi"));
        history.add(AiMessage.tool(run, 2, "orphan", "private"));
        history.add(AiMessage.assistant(run, 3, "Kết quả", Map.of()));
        assertCode(() -> summarizer.buildContext(scope, "Hi", List.of()), LlmErrorCode.LLM_INVALID_CONTEXT);
        verifyNoInteractions(llm);
    }

    @Test
    void refusesOversizedCurrentInputWithoutTryingToSummarizeIt() throws Exception {
        var summarizer = summarizer(4500, 3000, 200);
        turn("Cũ", "Cũ");
        assertCode(() -> summarizer.buildContext(scope, "private ".repeat(2000), List.of()), LlmErrorCode.LLM_CONTEXT_LIMIT);
        verifyNoInteractions(llm);
    }

    private AiChatStore.Input input(int limit) {
        long covered = snapshot == null ? 0 : snapshot.getCoveredThroughSequence();
        return new AiChatStore.Input(conversation, snapshot, history.stream()
                .filter(row -> row.getSequenceNumber() > covered).limit(limit).toList());
    }
    private AiChatRun run() {
        var run = AiChatRun.pending(conversation, UUID.randomUUID(), "a".repeat(64));
        run.setId(UUID.randomUUID()); run.start(NOW);
        return run;
    }
    private void turn(String user, String answer) {
        var run = run();
        history.add(AiMessage.user(run, history.size() + 1L, user));
        history.add(AiMessage.assistant(run, history.size() + 1L, answer, Map.of()));
        run.complete(NOW);
    }
    private void toolTurn() {
        var run = run();
        history.add(AiMessage.user(run, history.size() + 1L, "Lượt cũ"));
        history.add(AiMessage.assistant(run, history.size() + 1L, null, Map.of("toolCalls", List.of(
                Map.of("id", "call-1", "name", "searchCourts", "arguments", "{}")))));
        history.add(AiMessage.tool(run, history.size() + 1L, "call-1", "Hà Nội"));
        history.add(AiMessage.assistant(run, history.size() + 1L, "Có sân", Map.of()));
        run.complete(NOW);
    }
    private static void assertCode(Runnable operation, LlmErrorCode code) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(code));
    }
}
