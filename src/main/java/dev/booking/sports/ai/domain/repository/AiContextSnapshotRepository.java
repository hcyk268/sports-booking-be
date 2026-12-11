package dev.booking.sports.ai.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import dev.booking.sports.ai.domain.conversation.AiContextSnapshot;

public interface AiContextSnapshotRepository extends JpaRepository<AiContextSnapshot, UUID> {
    Optional<AiContextSnapshot> findByConversationId(UUID conversationId);
}
