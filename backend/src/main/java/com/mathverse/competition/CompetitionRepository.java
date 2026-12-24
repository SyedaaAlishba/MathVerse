package com.mathverse.competition;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CompetitionRepository extends JpaRepository<Competition, UUID> {

    List<Competition> findByStatus(CompetitionStatus status);

    Optional<Competition> findFirstByOrderByCreatedAtDesc();

    List<Competition> findAllByOrderByCreatedAtDesc();

    /**
     * Transaction-scoped advisory lock serializing competition creation
     * (check-and-insert), matching the bootstrap/Super Over convention:
     * acquired before re-reading the current competition so concurrent
     * requests cannot both observe an ended (COMPLETED/ARCHIVED) predecessor
     * and insert two current competitions. Released automatically at commit
     * or rollback of the creating transaction.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(900006)", nativeQuery = true)
    void acquireCompetitionCreationLock();

    /** Transaction-scoped advisory lock serializing competition deletion.
     *  Acquired before re-reading the competition so concurrent requests
     *  cannot both observe a COMPLETED competition and proceed to delete
     *  (or both block deletion with stale data). Released automatically at
     *  commit or rollback of the deleting transaction.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(900007)", nativeQuery = true)
    void acquireCompetitionDeletionLock();
}
