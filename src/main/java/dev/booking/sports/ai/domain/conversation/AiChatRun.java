package dev.booking.sports.ai.domain.conversation;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.util.Assert;

import dev.booking.sports.shared.persistence.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "ai_chat_runs")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AiChatRun extends BaseEntity {
    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Column(name = "client_message_id", nullable = false, updatable = false)
    private UUID clientMessageId;

    @Column(name = "request_hash", nullable = false, length = 64, updatable = false)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "error_code", length = 100)
    private String errorCode;

    @Version
    @Column(nullable = false)
    private Long version;

    /** requestHash is a server-generated SHA-256 of the input, used to detect conflicting retries. */
    public static AiChatRun pending(AiConversation conversation, UUID clientMessageId, String requestHash) {
        Assert.notNull(conversation, "Conversation is required");
        Assert.notNull(conversation.getId(), "Conversation must be persisted first");
        Assert.notNull(clientMessageId, "Client message ID is required");
        Assert.isTrue(requestHash != null && requestHash.matches("[0-9a-f]{64}"), "Invalid request hash");
        var run = new AiChatRun();
        run.conversationId = conversation.getId();
        run.clientMessageId = clientMessageId;
        run.requestHash = requestHash;
        run.status = Status.PENDING;
        return run;
    }

    public void start(Instant now) {
        Assert.state(status == Status.PENDING, "Only a pending run can start");
        startedAt = timestamp(now);
        status = Status.RUNNING;
    }

    public void complete(Instant now) {
        requireRunning();
        finish(Status.COMPLETED, null, now);
    }

    public void fail(String errorCode, Instant now) {
        Assert.isTrue(errorCode != null && errorCode.matches("[A-Z][A-Z0-9_]{0,99}"),
                "A safe application error code is required");
        finish(Status.FAILED, errorCode, now);
    }

    public void cancel(Instant now) {
        finish(Status.CANCELLED, null, now);
    }

    public void requireRunning() {
        Assert.state(status == Status.RUNNING, "Run is not running");
    }

    private void finish(Status target, String errorCode, Instant now) {
        Assert.state(status == Status.PENDING || status == Status.RUNNING, "Run is already finished");
        var finished = timestamp(now);
        Assert.isTrue(startedAt == null || !finished.isBefore(startedAt), "Run cannot finish before it starts");
        this.finishedAt = finished;
        this.errorCode = errorCode;
        this.status = target;
    }

    private static Instant timestamp(Instant value) {
        Assert.notNull(value, "Run timestamp is required");
        return value.truncatedTo(ChronoUnit.MICROS);
    }

    public enum Status { PENDING, RUNNING, COMPLETED, FAILED, CANCELLED }
}
