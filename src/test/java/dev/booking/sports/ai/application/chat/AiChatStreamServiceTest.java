package dev.booking.sports.ai.application.chat;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.booking.sports.ai.api.dto.*;
import dev.booking.sports.ai.application.AiChatService;
import dev.booking.sports.ai.domain.conversation.AiChatRun;
import dev.booking.sports.identity.publicapi.*;
import dev.booking.sports.shared.exception.ApiException;

class AiChatStreamServiceTest {
    private final AiChatService chat = mock(AiChatService.class);
    private final StreamSessionVerifier sessions = mock(StreamSessionVerifier.class);
    private final UUID owner = UUID.randomUUID();
    private final AiChatRequest request = new AiChatRequest(null, UUID.randomUUID(), "Hi");

    private AiChatService.Prepared prepared() {
        return new AiChatService.Prepared(request, new CurrentActor(owner, Set.of("ROLE_CUSTOMER")),
                new AiChatStore.Started(new AiChatRunContext(UUID.randomUUID(), UUID.randomUUID(), owner), true));
    }

    private void setup() {
        when(sessions.authenticate("Bearer test")).thenReturn(new StreamSession(owner, "jti", 1, Instant.now().plusSeconds(60)));
        when(sessions.isActive(any())).thenReturn(true);
        when(chat.prepare(request)).thenAnswer(ignored -> prepared());
    }

    @Test
    void completedModelTasksDoNotFreeSlotsWhileTheResponseWriterIsStillBlocked() throws Exception {
        setup();
        var blockedWriters = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var finishedWrites = new AtomicInteger();
        var timeouts = new CopyOnWriteArrayList<Runnable>();
        when(chat.execute(any(), any())).thenAnswer(call -> {
            AiChatService.Prepared prepared = call.getArgument(0);
            return new AiChatResponse(prepared.started().scope().conversationId(), request.clientMessageId(),
                    prepared.started().scope().runId(), AiChatRun.Status.COMPLETED, "Hi", List.of(), null);
        });
        var service = new AiChatStreamService(chat, sessions, Executors.newVirtualThreadPerTaskExecutor(),
                Executors.newVirtualThreadPerTaskExecutor(), timeout -> new SseEmitter(timeout) {
                    @Override public void onTimeout(Runnable callback) { timeouts.add(callback); }
                    @Override public void send(SseEventBuilder event) {
                        blockedWriters.countDown();
                        try { release.await(); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
                    }
                    @Override public void complete() { finishedWrites.incrementAndGet(); }
                });
        try {
            service.open(request, "Bearer test"); service.open(request, "Bearer test");
            assertThat(blockedWriters.await(5, TimeUnit.SECONDS)).isTrue();
            timeouts.forEach(Runnable::run);
            assertThatThrownBy(() -> service.open(request, "Bearer test")).isInstanceOfSatisfying(ApiException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(AiChatErrorCode.AI_CHAT_STREAM_LIMIT));
            verify(chat, times(2)).prepare(request);
            release.countDown();
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(finishedWrites.get()).isGreaterThanOrEqualTo(2));
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThatCode(() -> service.open(request, "Bearer test")).doesNotThrowAnyException());
        }
        finally { release.countDown(); service.shutdown(); }
    }

    @Test
    void rejectsTheNewRunAndReleasesCapacityIfWorkerSubmissionFails() {
        setup();
        var workers = mock(ExecutorService.class);
        doThrow(new RejectedExecutionException()).when(workers).execute(any());
        var service = new AiChatStreamService(chat, sessions, workers, Executors.newVirtualThreadPerTaskExecutor(), SseEmitter::new);
        try {
            for (int index = 0; index < 3; index++) {
                assertThatThrownBy(() -> service.open(request, "Bearer test")).isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(AiChatErrorCode.AI_CHAT_STREAM_UNAVAILABLE));
            }
            verify(chat, times(3)).reject(any());
        }
        finally { service.shutdown(); }
    }

    @Test
    void rechecksExpiryAfterAuthenticationStoreIoBeforeSendingAnyFrame() throws Exception {
        setup();
        var expiry = Instant.now().plusSeconds(2);
        when(sessions.authenticate("Bearer test")).thenReturn(new StreamSession(owner, "jti", 1, expiry));
        var checking = new CountDownLatch(1);
        var releaseCheck = new CountDownLatch(1);
        var sent = new AtomicInteger();
        var completed = new CountDownLatch(1);
        when(sessions.isActive(any())).thenAnswer(ignored -> {
            checking.countDown(); releaseCheck.await(); return true;
        });
        when(chat.execute(any(), any())).thenAnswer(call -> {
            AiChatService.Prepared prepared = call.getArgument(0);
            return new AiChatResponse(prepared.started().scope().conversationId(), request.clientMessageId(),
                    prepared.started().scope().runId(), AiChatRun.Status.COMPLETED, "Private reply", List.of(), null);
        });
        var service = new AiChatStreamService(chat, sessions, Executors.newVirtualThreadPerTaskExecutor(),
                Executors.newVirtualThreadPerTaskExecutor(), timeout -> new SseEmitter(timeout) {
                    @Override public void send(SseEventBuilder event) { sent.incrementAndGet(); }
                    @Override public void complete() { completed.countDown(); }
                });
        try {
            service.open(request, "Bearer test");
            assertThat(checking.await(1, TimeUnit.SECONDS)).isTrue();
            await().atMost(Duration.ofSeconds(3)).until(() -> Instant.now().isAfter(expiry));
            releaseCheck.countDown();
            assertThat(completed.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(sent).hasValue(0);
        }
        finally { releaseCheck.countDown(); service.shutdown(); }
    }
}
