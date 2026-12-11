package dev.booking.sports.ai.domain.repository;

import java.util.UUID;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import dev.booking.sports.ai.domain.action.AiAction;

public interface AiActionRepository extends JpaRepository<AiAction, UUID> {
    List<AiAction> findByRunIdAndCustomerIdOrderByCreatedAtAscIdAsc(UUID runId, UUID customerId);
}
