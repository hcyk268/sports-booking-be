package dev.booking.sports.ai.domain.conversation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.util.Assert;

import dev.booking.sports.shared.persistence.CreatableEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "ai_messages")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AiMessage extends CreatableEntity {
    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "sequence_number", nullable = false, updatable = false)
    private long sequenceNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private Role role;

    @Column(columnDefinition = "text", updatable = false)
    private String content;

    @Column(name = "tool_call_id", length = 200, updatable = false)
    private String toolCallId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb", updatable = false)
    private Map<String, Object> metadata;

    public static AiMessage user(AiChatRun run, long sequence, String content) {
        Assert.notNull(run, "Run is required");
        Assert.state(run.getStatus() == AiChatRun.Status.PENDING || run.getStatus() == AiChatRun.Status.RUNNING,
                "Run is already finished");
        Assert.hasText(content, "User message is required");
        return create(run, sequence, Role.USER, content, null, Map.of());
    }

    /** Metadata can preserve structured tool calls when the assistant has no text content. */
    public static AiMessage assistant(AiChatRun run, long sequence, String content, Map<String, Object> metadata) {
        Assert.notNull(run, "Run is required");
        run.requireRunning();
        return create(run, sequence, Role.ASSISTANT, content, null, metadata);
    }

    public static AiMessage tool(AiChatRun run, long sequence, String toolCallId, String content) {
        Assert.notNull(run, "Run is required");
        run.requireRunning();
        Assert.hasText(toolCallId, "Tool call ID is required");
        Assert.isTrue(toolCallId.length() <= 200, "Tool call ID is too long");
        Assert.hasText(content, "Tool result is required");
        return create(run, sequence, Role.TOOL, content, toolCallId, Map.of());
    }

    private static AiMessage create(AiChatRun run, long sequence, Role role, String content,
            String toolCallId, Map<String, Object> metadata) {
        Assert.notNull(run.getId(), "Run must be persisted first");
        Assert.isTrue(sequence > 0, "Message sequence must be positive");
        Assert.notNull(metadata, "Message metadata is required");
        Assert.noNullElements(metadata.keySet(), "Metadata keys must not be null");
        boolean hasContent = content != null && !content.isBlank();
        Assert.isTrue(hasContent || !metadata.isEmpty(), "Message must have content or metadata");
        var message = new AiMessage();
        message.conversationId = run.getConversationId();
        message.runId = run.getId();
        message.sequenceNumber = sequence;
        message.role = role;
        message.content = hasContent ? content : null;
        message.toolCallId = toolCallId;
        message.metadata = new LinkedHashMap<>(metadata);
        return message;
    }

    public Map<String, Object> getMetadata() {
        return Collections.unmodifiableMap(metadata);
    }

    public enum Role { USER, ASSISTANT, TOOL }
}
