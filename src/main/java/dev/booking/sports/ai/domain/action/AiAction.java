package dev.booking.sports.ai.domain.action;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.util.Assert;

import dev.booking.sports.ai.domain.conversation.AiChatRun;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "ai_action_proposals")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AiAction {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "conversation_id", updatable = false)
    private UUID conversationId;

    @Column(name = "run_id", updatable = false)
    private UUID runId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 40, updatable = false)
    private Type type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private Status status;

    @Column(nullable = false, columnDefinition = "text", updatable = false)
    private String payload;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    public static AiAction prepare(UUID customerId, Type type, String payload, Instant now, Instant expiry) {
        Assert.notNull(customerId, "customer is required");
        Assert.notNull(type, "Action type is required");
        Assert.hasText(payload, "Action payload is required");
        Assert.notNull(now, "Creation time is required");
        Assert.notNull(expiry, "Expiry is required");
        // Match PostgreSQL timestamp precision so the response uses the persisted deadline.
        now = now.truncatedTo(ChronoUnit.MICROS);
        expiry = expiry.truncatedTo(ChronoUnit.MICROS);
        Assert.isTrue(expiry.isAfter(now), "Action expiry must be later than creation");
        var action = new AiAction();
        action.customerId = customerId;
        action.type = type;
        action.status = Status.PENDING_CONFIRMATION;
        action.payload = payload;
        action.createdAt = now;
        action.expiresAt = expiry;
        return action;
    }

    public void linkToRun(AiChatRun run) {
        Assert.state(id == null, "Link the action before persisting it");
        Assert.state(runId == null, "Action already belongs to a run");
        Assert.notNull(run, "Run is required");
        Assert.notNull(run.getId(), "Run must be persisted first");
        run.requireRunning();
        conversationId = run.getConversationId();
        runId = run.getId();
    }

    public enum Type { CREATE_BOOKING, CANCEL_BOOKING, PAYMENT_CHECKOUT }
    public enum Status { PENDING_CONFIRMATION }
}
