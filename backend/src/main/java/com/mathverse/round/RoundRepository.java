package com.mathverse.round;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoundRepository extends JpaRepository<Round, UUID> {

    List<Round> findByCompetitionIdOrderByRoundNumberAsc(UUID competitionId);

    Optional<Round> findByCompetitionIdAndRoundNumber(UUID competitionId, Short roundNumber);

    Optional<Round> findByCompetitionIdAndStatus(UUID competitionId, RoundStatus status);

    long countByStatus(RoundStatus status);

    List<Round> findByStatus(RoundStatus status);

    List<Round> findByStatusAndDeadlineAtLessThanEqual(RoundStatus status, Instant deadlineAt);

    @Query(value = "SELECT pg_advisory_xact_lock(900002)", nativeQuery = true)
    void acquireRoundWriteLock();

    /** Row-level {@code PESSIMISTIC_WRITE} lock for lifecycle transitions on a single round. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Round r WHERE r.id = :id")
    Optional<Round> findByIdForUpdate(@Param("id") UUID id);
}
