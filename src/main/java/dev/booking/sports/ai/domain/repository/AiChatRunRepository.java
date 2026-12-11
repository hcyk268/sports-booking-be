package dev.booking.sports.ai.domain.repository;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import dev.booking.sports.ai.domain.conversation.AiChatRun;

public interface AiChatRunRepository extends JpaRepository<AiChatRun, UUID> {
    Optional<AiChatRun> findByConversationIdAndClientMessageId(UUID conversationId, UUID clientMessageId);

    Optional<AiChatRun> findByConversationIdAndStatusIn(UUID conversationId, Collection<AiChatRun.Status> statuses);

    @Query("""
            select r from AiChatRun r, AiConversation c
            where r.id = :runId and r.conversationId = c.id and c.ownerId = :ownerId
            """)
    Optional<AiChatRun> findOwnedById(@Param("runId") UUID runId, @Param("ownerId") UUID ownerId);
}
