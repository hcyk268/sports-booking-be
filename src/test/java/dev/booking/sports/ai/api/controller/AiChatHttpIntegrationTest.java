package dev.booking.sports.ai.api.controller;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

import java.io.*;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dev.booking.sports.ai.domain.repository.AiChatRunRepository;
import dev.booking.sports.booking.publicapi.BookingActionFacade;
import dev.booking.sports.court.publicapi.CourtDiscoveryFacade;
import dev.booking.sports.identity.infrastructure.redis.AuthRedisKeys;
import dev.booking.sports.identity.infrastructure.security.JwtTokenProvider;
import dev.booking.sports.support.*;

/** Real Tomcat, JWT/Redis authentication, PostgreSQL persistence and a fake HTTP model. */
@IntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.cors.allowed-origins=https://widget.test")
class AiChatHttpIntegrationTest extends BaseIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Queue<String> REQUESTS = new ConcurrentLinkedQueue<>();
    private static final ExecutorService HTTP_THREADS = Executors.newVirtualThreadPerTaskExecutor();
    private static final HttpServer MODEL = model();
    private static volatile Function<String, Reply> responder;
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JwtTokenProvider tokens;
    @Autowired private AiChatRunRepository runs;
    @MockitoBean private CourtDiscoveryFacade courts;
    @MockitoBean private BookingActionFacade bookings;
    private HttpClient client;
    private ExecutorService readers;
    private UUID owner;
    private String token;
    private String jti;
    private final List<InputStream> bodies = new ArrayList<>();
    private final List<String> redisKeys = new ArrayList<>();
    private final List<CountDownLatch> gates = new ArrayList<>();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("app.llm.enabled", () -> true);
        registry.add("app.llm.api-key", () -> "test-api-key");
        registry.add("app.llm.model", () -> "test-model");
        registry.add("app.llm.base-url", () -> "http://127.0.0.1:" + MODEL.getAddress().getPort() + "/v1");
        registry.add("app.llm.timeout", () -> "15s");
        registry.add("app.llm.max-retries", () -> 0);
    }
    @BeforeEach void setup() {
        REQUESTS.clear(); responder = ignored -> new Reply(200, answer("Xin chào"));
        owner = user(); jti = UUID.randomUUID().toString(); token = access(owner, jti);
        client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1).build();
        readers = Executors.newVirtualThreadPerTaskExecutor();
    }
    @AfterEach void cleanup() throws Exception {
        gates.forEach(CountDownLatch::countDown);
        for (var body : bodies) body.close();
        readers.shutdownNow(); client.close();
        redis.delete(redisKeys);
    }
    @AfterAll static void shutdown() { MODEL.stop(0); HTTP_THREADS.close(); }

    @Test
    void requiresBearerAuthenticationAndReturnsJsonErrorsBeforeSseStarts() throws Exception {
        for (String path : List.of("/conversations", "/conversations/" + UUID.randomUUID(),
                "/conversations/" + UUID.randomUUID() + "/messages", "/runs/" + UUID.randomUUID())) {
            assertThat(send("GET", path, null, null, "application/json").statusCode()).isEqualTo(401);
        }
        var body = input(null, UUID.randomUUID(), "Hi");
        assertThat(send("POST", "/chat", body, null, "application/json").statusCode()).isEqualTo(401);
        assertThat(send("POST", "/chat/stream", body, null, "text/event-stream").statusCode()).isEqualTo(401);
        assertThat(send("POST", "/chat/stream", body, tokens.issueRefreshToken(owner, jti, 1), "text/event-stream").statusCode()).isEqualTo(401);
        for (String path : List.of("/chat", "/chat/stream")) {
            var invalid = send("POST", path, "{\"message\":\" \"}", token, path.endsWith("stream") ? "text/event-stream" : "application/json");
            assertThat(invalid.statusCode()).isEqualTo(400);
            assertThat(invalid.headers().firstValue("content-type").orElseThrow()).startsWith("application/json");
            assertThat(JSON.readTree(invalid.body()).path("code").asText()).isEqualTo("VALIDATION_FAILED");
        }
        var malformed = send("POST", "/chat/stream", "{", token, "text/event-stream");
        assertThat(malformed.statusCode()).isEqualTo(400);
        assertThat(JSON.readTree(malformed.body()).path("code").asText()).isEqualTo("MALFORMED_JSON");
        assertThat(REQUESTS).isEmpty();
    }

    @Test
    void servesOwnedRestHistoryAndRunsWithIdempotentChatAndBoundedPagination() throws Exception {
        var body = input(null, UUID.randomUUID(), "Tìm sân");
        var first = data(send("POST", "/chat", body, token, "application/json"));
        assertThat(first.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(data(send("POST", "/chat", body, token, "application/json"))).isEqualTo(first);
        String conversation = first.path("conversationId").asText();
        String run = first.path("runId").asText();
        assertThat(data(send("GET", "/runs/" + run, null, token, "application/json"))).isEqualTo(first);
        var listing = data(send("GET", "/conversations?size=1", null, token, "application/json"));
        assertThat(listing.path("pagination").path("totalElements").intValue()).isEqualTo(1);
        assertThat(listing.toString()).doesNotContain("ownerId", "initialClientMessageId", "state");
        var history = data(send("GET", "/conversations/" + conversation + "/messages", null, token, "application/json"));
        assertThat(history.path("items").size()).isEqualTo(2);
        assertThat(history.path("items").get(0).path("sequenceNumber").intValue()).isEqualTo(2);
        assertThat(history.toString()).doesNotContain("metadata", "toolCalls", "requestHash");
        assertThat(data(send("GET", "/conversations/" + conversation, null, token, "application/json")).path("id").asText()).isEqualTo(conversation);
        assertThat(send("GET", "/conversations?size=51", null, token, "application/json").statusCode()).isEqualTo(400);
        assertThat(send("GET", "/conversations/" + conversation + "/messages?page=-1", null, token, "application/json").statusCode()).isEqualTo(400);
        String other = access(user(), UUID.randomUUID().toString());
        assertThat(data(send("GET", "/conversations", null, other, "application/json")).path("items").isEmpty()).isTrue();
        for (String path : List.of("/conversations/" + conversation, "/conversations/" + conversation + "/messages", "/runs/" + run)) {
            assertThat(send("GET", path, null, other, "application/json").statusCode()).isEqualTo(404);
        }
        assertThat(send("POST", "/chat/stream", input(UUID.fromString(conversation), UUID.randomUUID(), "Xem"), other,
                "text/event-stream").statusCode()).isEqualTo(404);
        assertThat(REQUESTS).hasSize(1);
    }

    @Test
    void limitsNewMessagesAcrossConversationsForRestAndSseButAllowsReplay() throws Exception {
        String firstBody = input(null, UUID.randomUUID(), "Xin chào");
        var first = data(send("POST", "/chat", firstBody, token, "application/json"));
        for (int i = 1; i < 20; i++) {
            data(send("POST", "/chat", input(null, UUID.randomUUID(), "Xin chào"), token, "application/json"));
        }
        for (String path : List.of("/chat", "/chat/stream")) {
            var rejected = send("POST", path, input(null, UUID.randomUUID(), "Thêm tin nhắn"), token,
                    path.endsWith("stream") ? "text/event-stream" : "application/json");
            assertThat(rejected.statusCode()).isEqualTo(429);
            assertThat(rejected.headers().firstValue("content-type").orElseThrow()).startsWith("application/json");
            assertThat(JSON.readTree(rejected.body()).path("code").asText()).isEqualTo("AI_CHAT_DAILY_LIMIT_EXCEEDED");
            assertThat(JSON.readTree(rejected.body()).path("message").asText()).contains("đạt giới hạn 20 tin nhắn hôm nay");
        }
        assertThat(data(send("POST", "/chat", firstBody, token, "application/json"))).isEqualTo(first);
        assertThat(REQUESTS).hasSize(20);
        assertThat(jdbc.queryForObject("select count(*) from ai_conversations where owner_id=?", Long.class, owner)).isEqualTo(20);
        String otherToken = access(user(), UUID.randomUUID().toString());
        data(send("POST", "/chat", input(null, UUID.randomUUID(), "Xin chào"), otherToken, "application/json"));
    }

    @Test
    void sendsToolProgressBeforeTheFinalModelResponseAndReplaysThePersistedResult() throws Exception {
        when(courts.getSearchOptions()).thenReturn(new CourtDiscoveryFacade.SearchOptions(List.of(), List.of("Hà Nội")));
        var release = gate();
        responder = ignored -> {
            if (REQUESTS.size() == 1) return new Reply(200, tool("getSearchOptions", "{}"));
            waitFor(release);
            return new Reply(200, answer("Có sân"));
        };
        String body = input(null, UUID.randomUUID(), "Tìm sân");
        var response = open(body);
        assertThat(response.headers().firstValue("cache-control").orElseThrow()).contains("no-store");
        assertThat(response.headers().firstValue("x-accel-buffering").orElseThrow()).isEqualTo("no");
        assertThat(response.headers().firstValue("access-control-allow-origin").orElseThrow()).isEqualTo("https://widget.test");
        var reader = reader(response);
        var started = frame(reader);
        assertThat(started).contains("event:run.started");
        var ids = event(started);
        assertThat(frame(reader)).contains("event:tool.requested", "getSearchOptions", "call-1");
        var completedTool = frame(reader);
        assertThat(completedTool).contains("event:tool.completed", "getSearchOptions").doesNotContain("Hà Nội", "arguments", "responseData");
        String run = ids.path("runId").asText();
        String conversation = ids.path("conversationId").asText();
        assertThat(data(send("GET", "/runs/" + run, null, token, "application/json")).path("status").asText()).isEqualTo("RUNNING");
        assertThat(data(send("GET", "/conversations/" + conversation + "/messages", null, token, "application/json")).path("items").size()).isEqualTo(1);
        release.countDown();
        var result = frame(reader);
        assertThat(result).contains("event:run.completed", "Có sân").doesNotContain("verifiedActor", owner.toString());
        assertThat(frame(reader)).isEmpty();
        var replay = reader(open(body));
        assertThat(frame(replay)).contains("event:run.completed", run);
        assertThat(frame(replay)).isEmpty();
        assertThat(REQUESTS).hasSize(2);
        verify(courts, times(1)).getSearchOptions();
    }

    @Test
    void streamsRealProposalsUsingTheActorCapturedBeforeTheWorkerThreadStarts() throws Exception {
        var booking = UUID.randomUUID();
        when(bookings.quoteCancellation(owner, booking)).thenReturn(new BookingActionFacade.OwnedBooking(booking, "BK123", 2L,
                "HELD", BigDecimal.TEN, "VND", Instant.now().plusSeconds(300), "Asia/Ho_Chi_Minh", List.of()));
        responder = ignored -> new Reply(200, REQUESTS.size() == 1
                ? tool("prepareBookingCancellation", "{\"bookingId\":\"" + booking + "\",\"reason\":\"private reason\"}") : answer("Đề xuất hủy"));
        var reader = reader(open(input(null, UUID.randomUUID(), "Chuẩn bị hủy")));
        assertThat(frame(reader)).contains("event:run.started");
        assertThat(frame(reader)).contains("event:tool.requested").doesNotContain("private reason", booking.toString());
        assertThat(frame(reader)).contains("event:tool.completed").doesNotContain("private reason");
        var result = event(frame(reader));
        assertThat(result.path("type").asText()).isEqualTo("run.completed");
        assertThat(result.path("data").path("actions").size()).isEqualTo(1);
        assertThat(result.path("data").path("actions").get(0).path("type").asText()).isEqualTo("CANCEL_BOOKING");
        assertThat(result.toString()).doesNotContain("cancellationBooking", "schemaVersion", "customerId", "ownerId");
        String run = result.path("runId").asText();
        assertThat(data(send("GET", "/runs/" + run, null, token, "application/json"))).isEqualTo(result.path("data"));
        verify(bookings).quoteCancellation(owner, booking);
    }

    @Test
    void streamsSafeRunFailuresAndRetriesWithoutAnotherGeneration() throws Exception {
        responder = ignored -> new Reply(500, "{\"error\":{\"message\":\"sensitive upstream body\"}}");
        String body = input(null, UUID.randomUUID(), "Hi");
        var reader = reader(open(body));
        assertThat(frame(reader)).contains("event:run.started");
        var failed = frame(reader);
        assertThat(failed).contains("event:run.failed", "LLM_UPSTREAM_ERROR").doesNotContain("sensitive upstream body");
        var result = event(failed).path("data");
        assertThat(data(send("GET", "/runs/" + result.path("runId").asText(), null, token, "application/json"))).isEqualTo(result);
        assertThat(frame(reader(open(body)))).contains("event:run.failed");
        assertThat(REQUESTS).hasSize(1);
    }

    @Test
    void enforcesStreamLimitBeforeCreatingAnotherRunAndReturnsRunningSnapshotForRetry() throws Exception {
        var release = gate();
        responder = ignored -> { waitFor(release); return new Reply(200, answer("Xong")); };
        String firstBody = input(null, UUID.randomUUID(), "Một");
        var first = reader(open(firstBody));
        var firstStarted = event(frame(first));
        var retry = reader(open(firstBody));
        assertThat(frame(retry)).contains("event:run.snapshot", "RUNNING");
        assertThat(frame(retry)).isEmpty();
        var second = reader(open(input(null, UUID.randomUUID(), "Hai")));
        assertThat(frame(second)).contains("event:run.started");
        var rejected = send("POST", "/chat/stream", input(null, UUID.randomUUID(), "Ba"), token, "text/event-stream");
        assertThat(rejected.statusCode()).isEqualTo(429);
        assertThat(JSON.readTree(rejected.body()).path("code").asText()).isEqualTo("AI_CHAT_STREAM_LIMIT");
        assertThat(data(send("GET", "/conversations", null, token, "application/json")).path("pagination").path("totalElements").intValue()).isEqualTo(2);
        var busy = send("POST", "/chat/stream", input(UUID.fromString(firstStarted.path("conversationId").asText()), UUID.randomUUID(), "Khác"),
                token, "text/event-stream");
        // The transport limit has precedence while both stream slots are occupied.
        assertThat(busy.statusCode()).isEqualTo(429);
        release.countDown();
        assertThat(frame(first)).contains("event:run.completed");
        assertThat(frame(second)).contains("event:run.completed");
        assertThat(REQUESTS).hasSize(2);
    }

    @Test
    void clientDisconnectDoesNotFailOrRepeatTheOwnedRun() throws Exception {
        var release = gate();
        responder = ignored -> { waitFor(release); return new Reply(200, answer("Đã xong")); };
        String body = input(null, UUID.randomUUID(), "Hi");
        var response = open(body);
        var started = event(frame(reader(response)));
        response.body().close(); release.countDown();
        var runId = UUID.fromString(started.path("runId").asText());
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(runs.findOwnedById(runId, owner).orElseThrow().getStatus().name()).isEqualTo("COMPLETED"));
        assertThat(data(send("POST", "/chat", body, token, "application/json")).path("runId").asText()).isEqualTo(runId.toString());
        assertThat(REQUESTS).hasSize(1);
    }

    @Test
    void revokedTokenStopsDeliveryWhileTheRunStillFinishesInPersistence() throws Exception {
        var release = gate();
        responder = ignored -> { waitFor(release); return new Reply(200, answer("Kết quả riêng")); };
        var response = open(input(null, UUID.randomUUID(), "Hi"));
        var reader = reader(response);
        var started = event(frame(reader));
        var key = AuthRedisKeys.accessTokenBlacklist(owner, jti);
        redisKeys.add(key); redis.opsForValue().set(key, "1", Duration.ofMinutes(5));
        release.countDown();
        assertThat(frame(reader)).isEmpty();
        var run = UUID.fromString(started.path("runId").asText());
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(runs.findOwnedById(run, owner).orElseThrow().getStatus().name()).isEqualTo("COMPLETED"));
        assertThat(send("GET", "/runs/" + run, null, token, "application/json").statusCode()).isEqualTo(401);
    }

    private UUID user() {
        var id = UUID.randomUUID();
        jdbc.update("insert into users (id, email, password_hash, full_name) values (?, ?, ?, ?)", id, id + "@ai-http.test", "unused", "AI HTTP");
        return id;
    }
    private String access(UUID user, String jti) {
        var key = AuthRedisKeys.tokenVersion(user); redisKeys.add(key);
        redis.opsForValue().set(key, "1", Duration.ofMinutes(5));
        return tokens.issueAccessToken(user, "ai-http@test.local", jti, 1, Set.of("CUSTOMER"), Set.of());
    }
    private HttpRequest.Builder request(String path, String bearer, String accept) {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ai" + path))
                .timeout(Duration.ofSeconds(15)).header("Accept", accept).header("Origin", "https://widget.test");
        if (bearer != null) builder.header("Authorization", "Bearer " + bearer);
        return builder;
    }
    private HttpResponse<String> send(String method, String path, String body, String bearer, String accept) throws Exception {
        var request = request(path, bearer, accept);
        if (body != null) request.header("Content-Type", "application/json");
        return client.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
    private HttpResponse<InputStream> open(String body) throws Exception {
        var response = client.send(request("/chat/stream", token, "text/event-stream").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofInputStream());
        bodies.add(response.body());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("content-type").orElseThrow()).startsWith("text/event-stream");
        return response;
    }
    private BufferedReader reader(HttpResponse<InputStream> response) { return new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8)); }
    private String frame(BufferedReader reader) throws Exception {
        return readers.submit(() -> {
            var result = new StringBuilder(); String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() && !result.isEmpty()) break;
                result.append(line).append('\n');
            }
            return result.toString();
        }).get(8, TimeUnit.SECONDS);
    }
    private static JsonNode event(String frame) {
        String data = frame.lines().filter(line -> line.startsWith("data:")).map(line -> line.substring(5)).reduce("", String::concat);
        return JSON.readTree(data);
    }
    private static JsonNode data(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).path("data");
    }
    private CountDownLatch gate() { var latch = new CountDownLatch(1); gates.add(latch); return latch; }
    private static void waitFor(CountDownLatch latch) {
        try { if (!latch.await(12, TimeUnit.SECONDS)) throw new IllegalStateException("Test model gate timed out"); }
        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
    }
    private static String input(UUID conversation, UUID clientMessageId, String text) {
        return JSON.writeValueAsString(new dev.booking.sports.ai.api.dto.AiChatRequest(conversation, clientMessageId, text));
    }
    private static String answer(String text) { return completion("{\"role\":\"assistant\",\"content\":" + JSON.writeValueAsString(text) + "}", "stop"); }
    private static String tool(String name, String args) {
        return completion("{\"role\":\"assistant\",\"tool_calls\":[{\"id\":\"call-1\",\"type\":\"function\",\"function\":{\"name\":"
                + JSON.writeValueAsString(name) + ",\"arguments\":" + JSON.writeValueAsString(args) + "}}]}", "tool_calls");
    }
    private static String completion(String message, String finish) {
        return "{\"id\":\"test\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"test-model\",\"choices\":[{\"index\":0,\"message\":"
                + message + ",\"finish_reason\":\"" + finish + "\"}]}";
    }
    private record Reply(int status, String body) { }
    private static HttpServer model() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); server.setExecutor(HTTP_THREADS);
            server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); REQUESTS.add(body);
                var reply = responder.apply(body); byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json"); exchange.sendResponseHeaders(reply.status(), bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
            });
            server.start(); return server;
        }
        catch (Exception failure) { throw new ExceptionInInitializerError(failure); }
    }
}
