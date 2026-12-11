package dev.booking.sports.ai.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import dev.booking.sports.ai.domain.conversation.AiChatRun;

import dev.booking.sports.ai.domain.conversation.AiMessage;

public interface AiMessageRepository extends JpaRepository<AiMessage, UUID> {
    Slice<AiMessage> findByConversationIdAndSequenceNumberGreaterThanOrderBySequenceNumberAsc(
            UUID conversationId, long sequenceNumber, Pageable pageable);

    Slice<AiMessage> findByConversationIdOrderBySequenceNumberDesc(UUID conversationId, Pageable pageable);

    List<AiMessage> findByRunIdOrderBySequenceNumberAsc(UUID runId);

    Optional<AiMessage> findFirstByRunIdOrderBySequenceNumberDesc(UUID runId);

    Optional<AiMessage> findByConversationIdAndSequenceNumber(UUID conversationId, long sequenceNumber);

    @Query("""
            select m from AiMessage m, AiChatRun r
            where m.conversationId = :conversationId and m.sequenceNumber > :afterSequence
              and m.runId = r.id and r.status = :status
            order by m.sequenceNumber
            """)
    Slice<AiMessage> findHistory(@Param("conversationId") UUID conversationId, @Param("afterSequence") long afterSequence,
            @Param("status") AiChatRun.Status status, Pageable pageable);
}
