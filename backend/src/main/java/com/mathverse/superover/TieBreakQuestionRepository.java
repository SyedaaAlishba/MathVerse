package com.mathverse.superover;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TieBreakQuestionRepository extends JpaRepository<TieBreakQuestion, UUID> {

    List<TieBreakQuestion> findByTieBreakIdOrderByQuestionNumberAsc(UUID tieBreakId);

    Optional<TieBreakQuestion> findByTieBreakIdAndQuestionNumber(UUID tieBreakId, Short questionNumber);

    long countByTieBreakId(UUID tieBreakId);

    boolean existsByQuestionId(UUID questionId);

    /** Row-level {@code PESSIMISTIC_WRITE} lock for serialized winner evaluation on a slot. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT q FROM TieBreakQuestion q WHERE q.id = :id")
    Optional<TieBreakQuestion> findByIdForUpdate(@Param("id") UUID id);
}
