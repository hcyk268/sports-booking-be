package dev.booking.sports.ai.application;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import dev.booking.sports.ai.api.dto.*;
import dev.booking.sports.ai.application.chat.AiChatErrorCode;
import dev.booking.sports.ai.application.chat.AiChatRunContext;
import dev.booking.sports.ai.application.chat.AiChatStore;
import dev.booking.sports.ai.domain.conversation.*;
import dev.booking.sports.ai.domain.repository.*;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.identity.publicapi.*;
import dev.booking.sports.payment.publicapi.PaymentActionFacade;
import dev.booking.sports.shared.exception.ApiException;
import dev.booking.sports.support.*;

@IntegrationTest
class AiChatServiceIntegrationTest extends BaseIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ConcurrentLinkedQueue<String> REQUESTS = new ConcurrentLinkedQueue<>();
    private static final ExecutorService HTTP_THREADS = Executors.newVirtualThreadPerTaskExecutor();
    private static final HttpServer SERVER = server();
    private static volatile Function<String, Reply> responder;

    @Autowired private AiChatService chat;
    @Autowired private AiMessageRepository messages;
    @Autowired private AiConversationRepository conversations;
    @Autowired private AiActionRepository actions;
    @Autowired private AiContextSnapshotRepository snapshots;
    @Autowired private AiChatStore store;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private CurrentActorProvider actors;
    @MockitoBean private CourtDiscoveryFacade courts;
    @MockitoBean private BookingActionFacade bookings;
    @MockitoBean private PaymentActionFacade payments;
    private UUID owner;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.llm.enabled", () -> true);
        registry.add("app.llm.api-key", () -> "test-api-key");
        registry.add("app.llm.model", () -> "test-model");
        registry.add("app.llm.base-url", () -> "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/v1");
        registry.add("app.llm.timeout", () -> "15s");
        registry.add("app.llm.max-retries", () -> 0);
        registry.add("app.ai.context.max-history-messages", () -> 4);
    }

    @BeforeEach
    void setup() {
        REQUESTS.clear();
        responder = ignored -> ok(answer("Xin chào"));
        owner = user();
        authenticate(owner);
    }

    @AfterAll
    static void shutdown() { SERVER.stop(0); HTTP_THREADS.close(); }

    @Test
    void persistsTurnsAndReplaysBothInitialAndKnownConversationRequests() {
        var request = request(null, "Tìm sân");
        var first = chat.chat(request);
        assertThat(first.status()).isEqualTo(AiChatRun.Status.COMPLETED);
        assertThat(first.message()).isEqualTo("Xin chào");
        assertThat(first.actions()).isEmpty();
        assertThat(chat.chat(request)).isEqualTo(first);
        assertThat(chat.chat(new AiChatRequest(first.conversationId(), request.clientMessageId(), request.message())))
                .isEqualTo(first);
        assertThat(REQUESTS).hasSize(1);
        assertCode(() -> chat.chat(new AiChatRequest(null, request.clientMessageId(), "Nội dung khác")),
                AiChatErrorCode.AI_CHAT_REQUEST_CONFLICT);

        var second = chat.chat(request(first.conversationId(), "Ở Hà Nội"));
        assertThat(second.status()).isEqualTo(AiChatRun.Status.COMPLETED);
        assertThat(second.runId()).isNotEqualTo(first.runId());
        var body = JSON.readTree(REQUESTS.stream().toList().get(1));
        assertThat(body.path("messages").toString()).contains("Tìm sân", "Xin chào", "Ở Hà Nội");
        assertThat(messages.findByRunIdOrderBySequenceNumberAsc(first.runId()))
                .extracting(AiMessage::getSequenceNumber).containsExactly(1L, 2L);
        assertThat(messages.findByRunIdOrderBySequenceNumberAsc(second.runId()))
                .extracting(AiMessage::getSequenceNumber).containsExactly(3L, 4L);
    }

    @Test
    void recordsToolExchangesAndReplaysThemWithRepeatedCallIdsInAnotherRun() {
        when(courts.getSearchOptions()).thenAnswer(ignored -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new CourtDiscoveryFacade.SearchOptions(List.of(), List.of("Hà Nội"));
        });
        responder = ignored -> ok(REQUESTS.size() % 2 == 1 ? tool("getSearchOptions", "{}") : answer("Có sân"));
        var first = chat.chat(request(null, "Các thành phố?"));
        assertThat(first.status()).isEqualTo(AiChatRun.Status.COMPLETED);
        var trace = messages.findByRunIdOrderBySequenceNumberAsc(first.runId());
        assertThat(trace).extracting(AiMessage::getRole).containsExactly(
                AiMessage.Role.USER, AiMessage.Role.ASSISTANT, AiMessage.Role.TOOL, AiMessage.Role.ASSISTANT);
        assertThat(trace.get(1).getMetadata()).containsKey("toolCalls");
        assertThat(trace.get(2).getToolCallId()).isEqualTo("call-1");
        assertThat(trace.get(2).getContent()).contains("Hà Nội");
        var second = chat.chat(request(first.conversationId(), "Kiểm tra lại"));
        assertThat(second.status()).isEqualTo(AiChatRun.Status.COMPLETED);
        assertThat(messages.findByRunIdOrderBySequenceNumberAsc(second.runId())).hasSize(4);
        assertThat(REQUESTS).hasSize(4);
        assertThat(REQUESTS.stream().toList().get(2)).contains("tool_call_id", "call-1", "Các thành phố?");
        REQUESTS.forEach(body -> assertThat(body).doesNotContain("aiChatRun", "aiChatTrace", "verifiedActor", owner.toString()));
        verify(courts, times(2)).getSearchOptions();
    }

    @ParameterizedTest
    @ValueSource(strings = {"prepareBooking", "prepareBookingCancellation", "preparePaymentCheckout"})
    void collectsPersistedProposalsForAllPreparationTools(String name) {
        var court = UUID.randomUUID();
        var booking = UUID.randomUUID();
        quoteFixtures(court, booking);
        String arguments = name.equals("prepareBooking")
                ? "{\"courtId\":\"" + court + "\",\"slots\":[{\"date\":\"2030-01-01\",\"startTime\":\"10:00\",\"endTime\":\"11:00\"}]}"
                : "{\"bookingId\":\"" + booking + "\"}";
        // These extra model-supplied fields must never select the owner or run.
        arguments = arguments.substring(0, arguments.length() - 1)
                + ",\"runId\":\"" + UUID.randomUUID() + "\",\"customerId\":\"" + UUID.randomUUID() + "\"}";
        String toolArguments = arguments;
        responder = ignored -> ok(REQUESTS.size() == 1 ? tool(name, toolArguments) : answer("Đề xuất sẵn sàng"));
        var request = request(null, "Chuẩn bị thao tác");
        var result = chat.chat(request);
        assertThat(result.status()).isEqualTo(AiChatRun.Status.COMPLETED);
        assertThat(result.actions()).hasSize(1);
        var action = actions.findById(result.actions().getFirst().actionId()).orElseThrow();
        assertThat(action.getRunId()).isEqualTo(result.runId());
        assertThat(action.getConversationId()).isEqualTo(result.conversationId());
        assertThat(action.getCustomerId()).isEqualTo(owner);
        assertThat(JSON.writeValueAsString(result.actions())).doesNotContain("bookingQuote", "cancellationBooking", "checkoutQuote", "schemaVersion");
        assertThat(conversations.findByIdAndOwnerId(result.conversationId(), owner).orElseThrow().getState())
                .containsEntry("pendingActionIds", List.of(action.getId().toString()));
        assertThat(chat.chat(request)).isEqualTo(result);
        assertThat(REQUESTS).hasSize(2);
    }

    @Test
    void retainsRealProposalsIfProviderFailsAndExcludesTheFailedTurnFromNextContext() {
        var court = UUID.randomUUID();
        var booking = UUID.randomUUID();
        quoteFixtures(court, booking);
        responder = ignored -> REQUESTS.size() == 1
                ? ok(tool("prepareBookingCancellation", "{\"bookingId\":\"" + booking + "\"}"))
                : new Reply(500, "{\"error\":{\"message\":\"private upstream detail\"}}");
        var request = request(null, "Nội dung lượt lỗi");
        var failed = chat.chat(request);
        assertThat(failed.status()).isEqualTo(AiChatRun.Status.FAILED);
        assertThat(failed.errorCode()).isEqualTo("LLM_UPSTREAM_ERROR");
        assertThat(failed.message()).isNull();
        assertThat(failed.actions()).hasSize(1);
        assertThat(chat.chat(request)).isEqualTo(failed);
        assertThat(REQUESTS).hasSize(2);
        responder = ignored -> ok(answer("Đã phục hồi"));
        var next = chat.chat(request(failed.conversationId(), "Thử lại lượt mới"));
        assertThat(next.status()).isEqualTo(AiChatRun.Status.COMPLETED);
        assertThat(REQUESTS.stream().toList().get(2)).doesNotContain("Nội dung lượt lỗi", "private upstream detail");
    }

    @Test
    void isolatesOwnersAndRejectsInvalidInputBeforeCallingTheModel() {
        var result = chat.chat(request(null, "Xin chào"));
        authenticate(user());
        assertCode(() -> chat.chat(request(result.conversationId(), "Xem lịch sử")), AiChatErrorCode.AI_CHAT_NOT_FOUND);
        assertCode(() -> chat.chat(new AiChatRequest(null, null, "Hi")), AiChatErrorCode.AI_CHAT_INVALID_REQUEST);
        assertCode(() -> chat.chat(request(null, " ")), AiChatErrorCode.AI_CHAT_INVALID_REQUEST);
        assertCode(() -> chat.chat(request(null, "a".repeat(20001))), AiChatErrorCode.AI_CHAT_INVALID_REQUEST);
        when(actors.currentActor()).thenReturn(Optional.empty());
        assertCode(() -> chat.chat(request(null, "Hi")), AiChatErrorCode.AI_CHAT_AUTHENTICATION_REQUIRED);
        assertThat(REQUESTS).hasSize(1);
    }

    @Test
    void concurrentInitialRetriesShareOneRunAndDoNotHoldATransactionWhileWaitingForLlm() throws Exception {
        var reachedModel = new CountDownLatch(1);
        var releaseModel = new CountDownLatch(1);
        responder = ignored -> {
            reachedModel.countDown();
            try { assertThat(releaseModel.await(10, TimeUnit.SECONDS)).isTrue(); }
            catch (InterruptedException failure) { throw new IllegalStateException(failure); }
            return ok(answer("Xong"));
        };
        var request = request(null, "Đồng thời");
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var completed = new ExecutorCompletionService<AiChatResponse>(executor);
            for (int index = 0; index < 2; index++) completed.submit(() -> { start.await(); return chat.chat(request); });
            start.countDown();
            try {
                assertThat(reachedModel.await(8, TimeUnit.SECONDS)).isTrue();
                var duplicate = completed.poll(5, TimeUnit.SECONDS).get();
                assertThat(duplicate.status()).isEqualTo(AiChatRun.Status.RUNNING);
                assertCode(() -> chat.chat(request(duplicate.conversationId(), "Lượt khác")), AiChatErrorCode.AI_CHAT_BUSY);
                assertCode(() -> chat.chat(new AiChatRequest(duplicate.conversationId(), request.clientMessageId(), "Khác")),
                        AiChatErrorCode.AI_CHAT_REQUEST_CONFLICT);
                releaseModel.countDown();
                var finalResult = completed.poll(5, TimeUnit.SECONDS).get();
                assertThat(finalResult.status()).isEqualTo(AiChatRun.Status.COMPLETED);
                assertThat(finalResult.runId()).isEqualTo(duplicate.runId());
                assertThat(messages.findByRunIdOrderBySequenceNumberAsc(finalResult.runId())).hasSize(2);
                assertThat(REQUESTS).hasSize(1);
            }
            finally { releaseModel.countDown(); }
        }
    }

    @Test
    void admitsOnlyOneConcurrentMessageWhenOneDailySlotRemains() throws Exception {
        for (int i = 0; i < 19; i++) {
            var prepared = chat.prepare(request(null, "Xin chào"));
            store.complete(prepared.started().scope(), "OK");
        }
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var completed = new ExecutorCompletionService<String>(executor);
            for (int i = 0; i < 2; i++) completed.submit(() -> {
                start.await();
                try { return chat.chat(request(null, "Thêm tin nhắn")).status().name(); }
                catch (ApiException failure) { return failure.getErrorCode().code(); }
            });
            start.countDown();
            assertThat(List.of(completed.poll(15, TimeUnit.SECONDS).get(), completed.poll(15, TimeUnit.SECONDS).get()))
                    .containsExactlyInAnyOrder("COMPLETED", "AI_CHAT_DAILY_LIMIT_EXCEEDED");
        }
        assertThat(REQUESTS).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from ai_conversations where owner_id=?", Long.class, owner)).isEqualTo(20);
    }

    @Test
    void countsOnlyRunsStartedWithinTheVietnamCalendarDayIncludingFailedRuns() {
        for (int i = 0; i < 20; i++) {
            var prepared = chat.prepare(request(null, "Xin chào"));
            store.fail(prepared.started().scope(), "TEST_FAILURE");
        }
        assertCode(() -> chat.prepare(request(null, "Đã hết lượt")), AiChatErrorCode.AI_CHAT_DAILY_LIMIT_EXCEEDED);
        var dayStart = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))
                .atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant();
        var previousDay = java.sql.Timestamp.from(dayStart.minusSeconds(1));
        jdbc.update("""
                update ai_chat_runs set started_at=?, finished_at=?
                where conversation_id in (select id from ai_conversations where owner_id=?)
                """, previousDay, previousDay, owner);
        assertThat(chat.chat(request(null, "Ngày mới" )).status()).isEqualTo(AiChatRun.Status.COMPLETED);
        assertThat(REQUESTS).hasSize(1);
    }

    @Test
    void compactsToolHistoryThroughNativeStructuredOutputAndMergesTheNextSummaryIncrementally() {
        when(courts.getSearchOptions()).thenReturn(new CourtDiscoveryFacade.SearchOptions(List.of(), List.of("Hà Nội")));
        String summary = "Ưu tiên sân cầu lông ở Hà Nội, chưa đặt sân.";
        responder = body -> {
            if (JSON.readTree(body).has("response_format")) return ok(answer(JSON.writeValueAsString(Map.of("summary", summary))));
            return ok(REQUESTS.size() == 1 ? tool("getSearchOptions", "{}") : answer("Đã ghi nhận"));
        };
        var first = chat.chat(request(null, "Nội dung cũ cần nén"));
        var second = chat.chat(request(first.conversationId(), "Nội dung gần nhất"));
        var request = request(first.conversationId(), "Tin nhắn hiện tại");
        var third = chat.chat(request);
        assertThat(third.status()).isEqualTo(AiChatRun.Status.COMPLETED);
        var snapshot = snapshots.findByConversationId(first.conversationId()).orElseThrow();
        assertThat(snapshot.getCoveredThroughSequence()).isEqualTo(4);
        assertThat(snapshot.getSummary()).isEqualTo(summary);
        assertThat(snapshot.getEstimatedTokens()).isPositive();
        assertThat(REQUESTS).hasSize(5); // first turn: two calls, second: one, third: summary + answer
        var summaryBody = JSON.readTree(REQUESTS.stream().toList().get(3));
        assertThat(summaryBody.path("response_format").path("type").asText()).isEqualTo("json_schema");
        assertThat(summaryBody.path("tools").isMissingNode() || summaryBody.path("tools").isEmpty()).isTrue();
        assertThat(summaryBody.path("messages").size()).isEqualTo(2);
        assertThat(summaryBody.path("messages").get(1).path("content").asText())
                .contains("Nội dung cũ cần nén", "call-1", "getSearchOptions", "Hà Nội")
                .doesNotContain("Nội dung gần nhất", "Tin nhắn hiện tại", owner.toString(), third.runId().toString());
        var summaryInput = JSON.readTree(summaryBody.path("messages").get(1).path("content").asText());
        assertThat(Instant.parse(summaryInput.path("history").get(0).path("createdAt").asText()))
                .isEqualTo(messages.findByRunIdOrderBySequenceNumberAsc(first.runId()).getFirst().getCreatedAt());
        var finalBody = JSON.readTree(REQUESTS.stream().toList().get(4));
        assertThat(finalBody.path("messages").toString()).contains(summary, "Nội dung gần nhất", "Tin nhắn hiện tại")
                .doesNotContain("Nội dung cũ cần nén", "tool_call_id");
        assertThat(messages.findByRunIdOrderBySequenceNumberAsc(first.runId())).hasSize(4);
        assertThat(messages.findByRunIdOrderBySequenceNumberAsc(second.runId())).hasSize(2);
        assertThat(chat.chat(request)).isEqualTo(third);
        assertThat(REQUESTS).hasSize(5);
        chat.chat(request(first.conversationId(), "Lượt bốn"));
        var fifth = chat.chat(request(first.conversationId(), "Lượt năm"));
        assertThat(fifth.status()).isEqualTo(AiChatRun.Status.COMPLETED);
        var merged = snapshots.findByConversationId(first.conversationId()).orElseThrow();
        assertThat(merged.getId()).isEqualTo(snapshot.getId());
        assertThat(merged.getVersion()).isGreaterThan(snapshot.getVersion());
        assertThat(merged.getCoveredThroughSequence()).isEqualTo(8);
        var mergedBody = JSON.readTree(REQUESTS.stream().toList().get(6));
        assertThat(mergedBody.path("messages").get(1).path("content").asText())
                .contains(summary, "Nội dung gần nhất", "Tin nhắn hiện tại").doesNotContain("Lượt bốn", "Lượt năm");
        verify(courts, times(1)).getSearchOptions();
    }

    @Test
    void failedSummaryDoesNotAdvanceSnapshotAndANewRunCanRetryCompaction() {
        when(courts.getSearchOptions()).thenReturn(new CourtDiscoveryFacade.SearchOptions(List.of(), List.of("Hà Nội")));
        responder = body -> ok(REQUESTS.size() == 1 ? tool("getSearchOptions", "{}") : answer("Đã ghi nhận"));
        var first = chat.chat(request(null, "Nội dung cũ"));
        chat.chat(request(first.conversationId(), "Gần nhất"));
        responder = ignored -> ok(answer("{\"summary\":\" \"}"));
        var failedRequest = request(first.conversationId(), "Lượt nén lỗi");
        var failed = chat.chat(failedRequest);
        assertThat(failed.status()).isEqualTo(AiChatRun.Status.FAILED);
        assertThat(failed.errorCode()).isEqualTo("LLM_INVALID_STRUCTURED_OUTPUT");
        assertThat(snapshots.findByConversationId(first.conversationId())).isEmpty();
        assertThat(messages.findByRunIdOrderBySequenceNumberAsc(first.runId())).hasSize(4);
        assertThat(chat.chat(failedRequest)).isEqualTo(failed);
        assertThat(REQUESTS).hasSize(4);
        responder = body -> ok(answer(JSON.readTree(body).has("response_format")
                ? "{\"summary\":\"Tìm sân ở Hà Nội\"}" : "Đã phục hồi"));
        var recovered = chat.chat(request(first.conversationId(), "Lượt mới"));
        assertThat(recovered.status()).isEqualTo(AiChatRun.Status.COMPLETED);
        assertThat(snapshots.findByConversationId(first.conversationId()).orElseThrow().getCoveredThroughSequence()).isEqualTo(4);
        assertThat(REQUESTS.stream().toList().get(4)).doesNotContain("Lượt nén lỗi");
    }

    @Test
    void snapshotWritesRequireOwnedRunningScopeACompletedBoundaryAndAnUnchangedVersion() {
        var first = chat.chat(request(null, "Lượt một"));
        chat.chat(request(first.conversationId(), "Lượt hai"));
        var started = store.begin(request(first.conversationId(), "Lượt đang chạy"), owner, "a".repeat(64));
        var scope = started.scope();
        try {
            assertCode(() -> store.saveSummary(scope, null, 1, "Sai mốc USER", 3), AiChatErrorCode.AI_CHAT_TRACE_INVALID);
            assertCode(() -> store.saveSummary(scope, null, 5, "Sai mốc RUNNING", 3), AiChatErrorCode.AI_CHAT_TRACE_INVALID);
            var foreign = new AiChatRunContext(scope.conversationId(), scope.runId(), user());
            assertCode(() -> store.saveSummary(foreign, null, 2, "Sai owner", 3), AiChatErrorCode.AI_CHAT_NOT_FOUND);
            assertThat(snapshots.findByConversationId(first.conversationId())).isEmpty();
            store.saveSummary(scope, null, 2, "Bản đầu", 3);
            var old = snapshots.findByConversationId(first.conversationId()).orElseThrow();
            store.saveSummary(scope, old, 4, "Bản mới", 3);
            assertCode(() -> store.saveSummary(scope, old, 4, "Bản cũ ghi đè", 3), AiChatErrorCode.AI_CHAT_SUMMARY_CONFLICT);
            assertCode(() -> store.saveSummary(scope, null, 4, "Tạo trùng", 3), AiChatErrorCode.AI_CHAT_SUMMARY_CONFLICT);
            var latest = snapshots.findByConversationId(first.conversationId()).orElseThrow();
            assertThat(latest.getSummary()).isEqualTo("Bản mới");
            assertThat(latest.getCoveredThroughSequence()).isEqualTo(4);
            assertCode(() -> store.saveSummary(scope, latest, 2, "Lùi mốc", 3), AiChatErrorCode.AI_CHAT_TRACE_INVALID);
        }
        finally { store.fail(scope, "AI_CHAT_FAILED"); }
    }

    private void quoteFixtures(UUID court, UUID booking) {
        var now = Instant.now();
        when(courts.getCourtDetails(court)).thenReturn(new CourtDiscoveryFacade.CourtDetails(
                court, "Cầu lông", "Sân A", "Địa chỉ", "Hà Nội", null, null, List.of(), null, List.of()));
        when(bookings.quoteBooking(eq(owner), eq(court), anyList())).thenReturn(new BookingActionFacade.BookingQuote(
                court, "Asia/Ho_Chi_Minh", List.of(new BookingActionFacade.QuotedSlot(LocalDate.of(2030, 1, 1),
                LocalTime.of(10, 0), LocalTime.of(11, 0), BigDecimal.TEN)), BigDecimal.TEN, "VND", now.plusSeconds(3600)));
        var owned = new BookingActionFacade.OwnedBooking(booking, "BK123", 7L, "PENDING_PAYMENT", BigDecimal.TEN, "VND",
                now.plusSeconds(300), "Asia/Ho_Chi_Minh", List.of(new BookingActionFacade.OwnedSlot(
                court, now.plusSeconds(3600), now.plusSeconds(7200), BigDecimal.TEN, "VND")));
        when(bookings.quoteCancellation(owner, booking)).thenReturn(owned);
        when(payments.quoteCheckout(eq(owner), eq(booking), nullable(String.class))).thenReturn(new PaymentActionFacade.CheckoutQuote(
                owned, PaymentActionFacade.Mode.CREATE, null, null, null, "BANK_TRANSFER", now.plusSeconds(300)));
    }

    private UUID user() {
        var id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, full_name) values (?, ?, ?, ?)",
                id, id + "@ai.test", "unused", "AI test");
        return id;
    }
    private void authenticate(UUID id) {
        when(actors.currentActor()).thenReturn(Optional.of(new CurrentActor(id, Set.of("ROLE_CUSTOMER"))));
    }
    private static AiChatRequest request(UUID conversation, String text) { return new AiChatRequest(conversation, UUID.randomUUID(), text); }
    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, AiChatErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getErrorCode()).isEqualTo(code));
    }
    private static Reply ok(String body) { return new Reply(200, body); }
    private static String answer(String text) { return completion("{\"role\":\"assistant\",\"content\":" + JSON.writeValueAsString(text) + "}", "stop"); }
    private static String tool(String name, String arguments) {
        return completion("{\"role\":\"assistant\",\"tool_calls\":[{\"id\":\"call-1\",\"type\":\"function\",\"function\":{\"name\":"
                + JSON.writeValueAsString(name) + ",\"arguments\":" + JSON.writeValueAsString(arguments) + "}}]}", "tool_calls");
    }
    private static String completion(String message, String finish) {
        return "{\"id\":\"test\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"test-model\",\"choices\":[{\"index\":0,\"message\":"
                + message + ",\"finish_reason\":\"" + finish + "\"}]}";
    }
    private record Reply(int status, String body) { }
    private static HttpServer server() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(HTTP_THREADS);
            server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                REQUESTS.add(body);
                var reply = responder.apply(body);
                byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
            });
            server.start();
            return server;
        }
        catch (Exception failure) { throw new ExceptionInInitializerError(failure); }
    }
}
