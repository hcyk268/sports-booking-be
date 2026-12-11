package dev.booking.sports.ai.application.chat;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongFunction;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import dev.booking.sports.ai.api.dto.AiChatEvent;
import dev.booking.sports.ai.api.dto.AiChatRequest;
import dev.booking.sports.ai.application.AiChatService;
import dev.booking.sports.identity.publicapi.StreamSession;
import dev.booking.sports.identity.publicapi.StreamSessionVerifier;
import dev.booking.sports.shared.exception.ApiException;
import jakarta.annotation.PreDestroy;

/** Request-bound progress stream. Disconnecting stops delivery while the owned run continues to persistence. */
@Service
public class AiChatStreamService {
    private static final int MAX_ACTIVE = 32;
    private static final int MAX_PER_USER = 2;
    private final AiChatService chat;
    private final StreamSessionVerifier sessions;
    private final ExecutorService workers;
    private final ExecutorService writers;
    private final LongFunction<SseEmitter> emitters;
    private final Map<UUID, Integer> users = new HashMap<>();
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
    private int active;
    private boolean stopping;

    @Autowired
    public AiChatStreamService(AiChatService chat, StreamSessionVerifier sessions) {
        this(chat, sessions, Executors.newVirtualThreadPerTaskExecutor(), Executors.newVirtualThreadPerTaskExecutor(), SseEmitter::new);
    }

    AiChatStreamService(AiChatService chat, StreamSessionVerifier sessions, ExecutorService workers,
            ExecutorService writers, LongFunction<SseEmitter> emitters) {
        this.chat = chat; this.sessions = sessions; this.workers = workers; this.writers = writers; this.emitters = emitters;
    }

    public SseEmitter open(AiChatRequest request, String authorization) {
        var session = sessions.authenticate(authorization);
        reserve(session.userId());
        AiChatService.Prepared prepared = null;
        Connection connection = null;
        boolean writerSubmitted = false;
        try {
            prepared = chat.prepare(request);
            if (!prepared.actor().userId().equals(session.userId())) throw new ApiException(AiChatErrorCode.AI_CHAT_AUTHENTICATION_REQUIRED);
            var deadline = Instant.now().plusSeconds(180);
            if (session.expiresAt().isBefore(deadline)) deadline = session.expiresAt();
            long timeout = deadline.toEpochMilli() - System.currentTimeMillis();
            if (timeout <= 0) throw new ApiException(AiChatErrorCode.AI_CHAT_STREAM_UNAVAILABLE);
            connection = new Connection(session, deadline, emitters.apply(timeout));
            connections.add(connection);
            var output = connection;
            var run = prepared;
            writers.execute(output::write);
            writerSubmitted = true;
            workers.execute(() -> {
                try {
                    output.finish(AiChatEvent.result(chat.execute(run, output::publish)));
                }
                catch (RuntimeException error) {
                    // Infrastructure failure can prevent even a FAILED run response. Do not publish exception details.
                    output.finish(new AiChatEvent("stream.error", run.started().scope().conversationId(),
                            run.started().scope().runId(), Map.of("code", "AI_CHAT_STREAM_UNAVAILABLE")));
                }
                finally { output.workFinished(); }
            });
            return output.emitter;
        }
        catch (RuntimeException failure) {
            try {
                if (connection != null) connection.close();
                if (prepared != null) chat.reject(prepared);
            }
            finally {
                if (connection == null) release(session.userId());
                else {
                    if (!writerSubmitted) connection.writerFinished();
                    connection.workFinished();
                }
            }
            if (failure instanceof RejectedExecutionException) throw new ApiException(AiChatErrorCode.AI_CHAT_STREAM_UNAVAILABLE);
            throw failure;
        }
    }

    private synchronized void reserve(UUID user) {
        if (stopping) throw new ApiException(AiChatErrorCode.AI_CHAT_STREAM_UNAVAILABLE);
        if (active >= MAX_ACTIVE || users.getOrDefault(user, 0) >= MAX_PER_USER) throw new ApiException(AiChatErrorCode.AI_CHAT_STREAM_LIMIT);
        users.merge(user, 1, Integer::sum); active++;
    }
    private synchronized void release(UUID user) {
        users.computeIfPresent(user, (id, count) -> count == 1 ? null : count - 1); active--;
    }

    @PreDestroy
    public void shutdown() {
        synchronized (this) { stopping = true; }
        connections.forEach(Connection::close);
        workers.shutdownNow(); writers.shutdownNow();
    }

    private record Frame(AiChatEvent event, boolean terminal) { }

    private final class Connection {
        private final StreamSession session;
        private final Instant deadline;
        private final SseEmitter emitter;
        private final BlockingQueue<Frame> frames = new ArrayBlockingQueue<>(64);
        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicBoolean workDone = new AtomicBoolean();
        private final AtomicBoolean writerDone = new AtomicBoolean();
        private final AtomicBoolean released = new AtomicBoolean();

        Connection(StreamSession session, Instant deadline, SseEmitter emitter) {
            this.session = session; this.deadline = deadline; this.emitter = emitter;
            emitter.onCompletion(this::disconnected);
            emitter.onError(error -> disconnected());
            emitter.onTimeout(this::disconnected);
        }
        void publish(AiChatEvent event) { enqueue(new Frame(event, false)); }
        void finish(AiChatEvent event) { enqueue(new Frame(event, true)); }
        private void enqueue(Frame frame) {
            if (!closed.get() && !frames.offer(frame)) disconnected();
        }
        private void disconnected() {
            if (closed.compareAndSet(false, true)) {
                frames.clear(); frames.offer(new Frame(null, true));
            }
            releaseIfDone();
        }
        void workFinished() { workDone.set(true); releaseIfDone(); }
        void writerFinished() { writerDone.set(true); releaseIfDone(); }
        private void releaseIfDone() {
            if (writerDone.get() && workDone.get() && released.compareAndSet(false, true)) {
                connections.remove(this);
                release(session.userId());
            }
        }
        void close() {
            disconnected();
            try { emitter.complete(); } catch (RuntimeException ignored) { }
        }
        void write() {
            try {
                while (!closed.get()) {
                    long remaining = deadline.toEpochMilli() - System.currentTimeMillis();
                    if (remaining <= 0) break;
                    var frame = frames.poll(Math.min(15000, remaining), TimeUnit.MILLISECONDS);
                    if (closed.get() || !Instant.now().isBefore(deadline) || !sessions.isActive(session)
                            || closed.get() || !Instant.now().isBefore(deadline)) break;
                    if (frame == null) emitter.send(SseEmitter.event().comment("heartbeat"));
                    else {
                        emitter.send(SseEmitter.event().name(frame.event().type()).data(frame.event(), org.springframework.http.MediaType.APPLICATION_JSON));
                        if (frame.terminal()) break;
                    }
                }
            }
            catch (IOException | RuntimeException ignored) { /* A broken stream must not fail or rerun the model. */ }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { close(); writerFinished(); }
        }
    }
}
