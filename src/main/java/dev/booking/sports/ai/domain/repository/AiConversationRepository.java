package dev.booking.sports.ai.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import dev.booking.sports.ai.domain.conversation.AiConversation;
import jakarta.persistence.LockModeType;

public interface AiConversationRepository extends JpaRepository<AiConversation, UUID> {
    Optional<AiConversation> findByIdAndOwnerId(UUID id, UUID ownerId);

    Optional<AiConversation> findByOwnerIdAndInitialClientMessageId(UUID ownerId, UUID initialClientMessageId);

    Page<AiConversation> findByOwnerIdOrderByUpdatedAtDescIdDesc(UUID ownerId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from AiConversation c where c.id = :conversationId and c.ownerId = :ownerId")
    Optional<AiConversation> findOwnedForUpdate(@Param("conversationId") UUID conversationId,
            @Param("ownerId") UUID ownerId);
}
