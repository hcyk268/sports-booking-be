package dev.booking.sports.ai.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;

import dev.booking.sports.ai.domain.conversation.AiMessage;

public interface AiMessageRepository extends JpaRepository<AiMessage, UUID> {
    Slice<AiMessage> findByConversationIdAndSequenceNumberGreaterThanOrderBySequenceNumberAsc(
            UUID conversationId, long sequenceNumber, Pageable pageable);

    Slice<AiMessage> findByConversationIdOrderBySequenceNumberDesc(UUID conversationId, Pageable pageable);

    List<AiMessage> findByRunIdOrderBySequenceNumberAsc(UUID runId);

    Optional<AiMessage> findByConversationIdAndSequenceNumber(UUID conversationId, long sequenceNumber);
}
