package dev.booking.sports.ai.domain.repository;

import java.util.UUID;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import dev.booking.sports.ai.domain.action.AiAction;

public interface AiActionRepository extends JpaRepository<AiAction, UUID> {
    List<AiAction> findByRunIdAndCustomerIdOrderByCreatedAtAscIdAsc(UUID runId, UUID customerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AiAction a where a.id = :id and a.customerId = :customerId")
    java.util.Optional<AiAction> findOwnedForUpdate(@Param("id") UUID id, @Param("customerId") UUID customerId);
}
