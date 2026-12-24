package com.mathverse.superover;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TieBreakRepository extends JpaRepository<TieBreak, UUID> {

    List<TieBreak> findByCompetitionId(UUID competitionId);

    Optional<TieBreak> findByCompetitionIdAndStatus(UUID competitionId, TieBreakStatus status);

    Optional<TieBreak> findByCompetitionIdAndPauseCause(UUID competitionId, PauseCause pauseCause);

    /** Row-level {@code PESSIMISTIC_WRITE} lock for serializing Super Over lifecycle transitions. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM TieBreak t WHERE t.id = :id")
    Optional<TieBreak> findByIdForUpdate(@Param("id") UUID id);

    /** Transaction-scoped advisory lock serializing all Super Over state changes. */
    @Query(value = "SELECT pg_advisory_xact_lock(900003)", nativeQuery = true)
    void acquireTieBreakWriteLock();

    /** Transaction-scoped advisory lock serializing Super Over creation (duplicate-execution prevention). */
    @Query(value = "SELECT pg_advisory_xact_lock(900004)", nativeQuery = true)
    void acquireTieBreakCreationLock();
}
