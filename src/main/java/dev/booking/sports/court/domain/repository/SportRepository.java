package dev.booking.sports.court.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import dev.booking.sports.court.domain.enums.SportStatus;
import dev.booking.sports.court.domain.model.Sport;
import jakarta.persistence.LockModeType;

public interface SportRepository extends JpaRepository<Sport, UUID> {

    Optional<Sport> findByCode(String code);
    List<Sport> findByStatus(SportStatus status, Sort sort);
    Optional<Sport> findByIdAndStatus(UUID id, SportStatus status);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select s from Sport s where s.id = :id")
    Optional<Sport> findForAssignment(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Sport s where s.id = :id")
    Optional<Sport> findForUpdate(@Param("id") UUID id);
}
