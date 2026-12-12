package dev.booking.sports.ai.application.chat;

import java.util.UUID;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.util.Assert;

/** Server-owned identifiers. This object is never a model tool parameter. */
public record AiChatRunContext(UUID conversationId, UUID runId, UUID ownerId) {
    public static final String KEY = "aiChatRun";

    public AiChatRunContext {
        Assert.notNull(conversationId, "Conversation is required");
        Assert.notNull(runId, "Run is required");
        Assert.notNull(ownerId, "Owner is required");
    }

    public static UUID runId(ToolContext context, UUID actorId) {
        var value = context.getContext().get(KEY);
        if (value == null) return null;
        Assert.isTrue(value instanceof AiChatRunContext, "Invalid chat run context");
        var run = (AiChatRunContext) value;
        Assert.isTrue(run.ownerId().equals(actorId), "Chat run actor mismatch");
        return run.runId();
    }
}
