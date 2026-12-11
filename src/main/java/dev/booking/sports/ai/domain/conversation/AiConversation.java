package dev.booking.sports.ai.domain.conversation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.util.Assert;

import dev.booking.sports.shared.persistence.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "ai_conversations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AiConversation extends BaseEntity {
    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(name = "initial_client_message_id", updatable = false)
    private UUID initialClientMessageId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> state = new LinkedHashMap<>();

    @Column(name = "last_message_sequence", nullable = false)
    private long lastMessageSequence;

    @Version
    @Column(nullable = false)
    private Long version;

    /** ownerId must come from the authenticated actor, never from model arguments. */
    public static AiConversation open(UUID ownerId) {
        Assert.notNull(ownerId, "Conversation owner is required");
        var conversation = new AiConversation();
        conversation.ownerId = ownerId;
        return conversation;
    }

    public static AiConversation open(UUID ownerId, UUID initialClientMessageId) {
        Assert.notNull(initialClientMessageId, "Initial client message ID is required");
        var conversation = open(ownerId);
        conversation.initialClientMessageId = initialClientMessageId;
        return conversation;
    }

    /** Reserve and append the message in the same transaction, with the conversation locked. */
    public long reserveMessageSequence() {
        lastMessageSequence = Math.incrementExact(lastMessageSequence);
        return lastMessageSequence;
    }

    public void replaceState(Map<String, Object> state) {
        Assert.notNull(state, "Conversation state is required");
        Assert.noNullElements(state.keySet(), "State keys must not be null");
        this.state = new LinkedHashMap<>(state);
    }

    public Map<String, Object> getState() {
        return Collections.unmodifiableMap(state);
    }
}
