package dev.booking.sports.notification.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;

import dev.booking.sports.identity.infrastructure.redis.AuthRedisKeys;
import dev.booking.sports.identity.infrastructure.security.JwtTokenProvider;
import dev.booking.sports.support.BaseIntegrationTest;
import dev.booking.sports.support.IntegrationTest;

/** Exercises real Tomcat HTTP writes, cancellation, and async dispatch, beyond MockMvc. */
@IntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.cors.allowed-origins=https://frontend.test")
@ExtendWith(OutputCaptureExtension.class)
class NotificationStreamHttpIntegrationTest extends BaseIntegrationTest {

    @LocalServerPort private int port;
    @Autowired private StringRedisTemplate redis;
    @Autowired private JwtTokenProvider tokens;
    @Autowired private NotificationSseRegistry registry;

    private UUID user;
    private String jti;
    private HttpClient client;
    private ExecutorService readers;
    private final List<InputStream> bodies = new ArrayList<>();

    @BeforeEach
    void setUp() {
        user = UUID.randomUUID();
        jti = UUID.randomUUID().toString();
        redis.opsForValue().set(AuthRedisKeys.tokenVersion(user), "1", Duration.ofMinutes(5));
        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5)).build();
        readers = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon(true).factory());
    }

    @AfterEach
    void cleanup() throws Exception {
        for (var body : bodies) body.close();
        redis.opsForValue().set(AuthRedisKeys.accessTokenBlacklist(user, jti), "1", Duration.ofMinutes(5));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            registry.publish(change(user));
            assertThat(registry.connectionCount()).isZero();
        });
        readers.shutdownNow();
        client.close();
        redis.delete(List.of(AuthRedisKeys.tokenVersion(user), AuthRedisKeys.accessTokenBlacklist(user, jti)));
    }

    @Test
    void streamsReadyAndRecipientScopedEventsOverRealHttp() throws Exception {
        var response = open();
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
        assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(response.headers().firstValue("X-Accel-Buffering").orElseThrow()).isEqualTo("no");
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin").orElseThrow())
                .isEqualTo("https://frontend.test");
        var reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
        assertThat(frame(reader)).contains("event:ready", "connectionId");

        var foreign = change(UUID.randomUUID());
        var own = change(user);
        registry.publish(foreign);
        registry.publish(own);

        assertThat(frame(reader)).contains("event:notification.changed", own.eventId().toString(), "READ_ALL")
                .doesNotContain(foreign.eventId().toString(), "recipientId", jti);
    }

    @Test
    void revocationEndsTheHttpStreamWithoutAppendingJson(CapturedOutput output) throws Exception {
        var response = open();
        var reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
        assertThat(frame(reader)).contains("event:ready");
        redis.opsForValue().set(AuthRedisKeys.accessTokenBlacklist(user, jti), "1", Duration.ofMinutes(5));

        registry.publish(change(user));

        assertThat(readers.submit(reader::readLine).get(5, TimeUnit.SECONDS)).isNull();
        assertThat(registry.connectionCount()).isZero();
        assertThat(output).doesNotContain("Unhandled exception", "Failure in @ExceptionHandler", "No converter");
    }

    @Test
    void clientCancellationReleasesTheConnectionWithoutErrorSpam(CapturedOutput output) throws Exception {
        var response = open();
        var reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
        assertThat(frame(reader)).contains("event:ready");
        response.body().close();

        await().pollInterval(Duration.ofMillis(100)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            registry.publish(change(user));
            assertThat(registry.connectionCount()).isZero();
        });

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(output).contains("clientDisconnected=true"));
        assertThat(output).doesNotContain("Unhandled exception", "Failure in @ExceptionHandler", "No converter", "status=500");
    }

    private HttpResponse<InputStream> open() throws Exception {
        String token = tokens.issueAccessToken(user, "stream@test.local", jti, 1, Set.of("CUSTOMER"), Set.of());
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/notifications/stream"))
                .timeout(Duration.ofSeconds(10)).header("Accept", "text/event-stream")
                .header("Origin", "https://frontend.test")
                .header("Authorization", "Bearer " + token).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        bodies.add(response.body());
        return response;
    }

    private String frame(BufferedReader reader) throws Exception {
        return readers.submit(() -> {
            StringBuilder frame = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() && !frame.isEmpty()) break;
                frame.append(line).append('\n');
            }
            return frame.toString();
        }).get(5, TimeUnit.SECONDS);
    }

    private NotificationChangedEvent change(UUID recipient) {
        return new NotificationChangedEvent(UUID.randomUUID(), recipient, NotificationChangedEvent.Action.READ_ALL, null);
    }
}
