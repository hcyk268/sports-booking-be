package dev.booking.sports.ai.domain.conversation;

import java.util.UUID;

import org.springframework.util.Assert;

import dev.booking.sports.shared.persistence.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "ai_context_snapshots")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AiContextSnapshot extends BaseEntity {
    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Column(nullable = false, columnDefinition = "text")
    private String summary;

    @Column(name = "covered_through_sequence", nullable = false)
    private long coveredThroughSequence;

    @Column(name = "estimated_tokens", nullable = false)
    private int estimatedTokens;

    @Version
    @Column(nullable = false)
    private Long version;

    public static AiContextSnapshot create(UUID conversationId, String summary, long coveredThroughSequence,
            int estimatedTokens) {
        Assert.notNull(conversationId, "Conversation is required");
        var snapshot = new AiContextSnapshot();
        snapshot.conversationId = conversationId;
        snapshot.replace(summary, coveredThroughSequence, estimatedTokens);
        return snapshot;
    }

    /** The caller chooses a completed turn boundary; replacing the summary never deletes history. */
    public void replace(String summary, long coveredThroughSequence, int estimatedTokens) {
        Assert.hasText(summary, "Context summary is required");
        Assert.isTrue(coveredThroughSequence > 0 && coveredThroughSequence >= this.coveredThroughSequence,
                "Summary boundary must not move backwards");
        Assert.isTrue(estimatedTokens >= 0, "Token estimate must not be negative");
        this.summary = summary;
        this.coveredThroughSequence = coveredThroughSequence;
        this.estimatedTokens = estimatedTokens;
    }
}
