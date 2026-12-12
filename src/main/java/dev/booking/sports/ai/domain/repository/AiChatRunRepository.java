package dev.booking.sports.ai.domain.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import dev.booking.sports.ai.domain.conversation.AiChatRun;

public interface AiChatRunRepository extends JpaRepository<AiChatRun, UUID> {
    @Query(value = """
            select 1 from pg_advisory_xact_lock(hashtextextended('ai-chat-daily:' || cast(:ownerId as text), 0))
            """, nativeQuery = true)
    int lockDailyLimit(@Param("ownerId") UUID ownerId);

    @Query("""
            select count(r) from AiChatRun r, AiConversation c
            where r.conversationId = c.id and c.ownerId = :ownerId
                and r.startedAt >= :start and r.startedAt < :end
            """)
    long countDailyMessages(@Param("ownerId") UUID ownerId, @Param("start") Instant start,
            @Param("end") Instant end);

    Optional<AiChatRun> findByConversationIdAndClientMessageId(UUID conversationId, UUID clientMessageId);

    Optional<AiChatRun> findByConversationIdAndStatusIn(UUID conversationId, Collection<AiChatRun.Status> statuses);

    @Query("""
            select r from AiChatRun r, AiConversation c
            where r.id = :runId and r.conversationId = c.id and c.ownerId = :ownerId
            """)
    Optional<AiChatRun> findOwnedById(@Param("runId") UUID runId, @Param("ownerId") UUID ownerId);
}
