package com.mathverse.question;

import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QuestionRepository extends JpaRepository<Question, UUID> {

    @Query(value = "SELECT pg_advisory_xact_lock(900001)", nativeQuery = true)
    void acquireSuperOverBankLock();

    /**
     * Questions assigned to a round. Questions are independent master records;
     * round assignment lives in {@code round_questions}.
     */
    @Query("""
            SELECT q FROM Question q
            JOIN com.mathverse.round.RoundQuestion rq ON rq.question = q
            WHERE rq.round.id = :roundId
            """)
    List<Question> findByRoundId(@Param("roundId") UUID roundId);

    @Query("""
            SELECT q FROM Question q
            JOIN com.mathverse.round.RoundQuestion rq ON rq.question = q
            WHERE rq.round.id = :roundId AND q.status = :status
            """)
    List<Question> findByRoundIdAndStatus(@Param("roundId") UUID roundId, @Param("status") QuestionStatus status);

    @Query("""
            SELECT q FROM Question q
            JOIN com.mathverse.round.RoundQuestion rq ON rq.question = q
            WHERE rq.round.id = :roundId AND q.status = :status
            ORDER BY q.createdAt ASC, q.id ASC
            """)
    List<Question> findByRoundIdAndStatusOrderByCreatedAtAscIdAsc(
            @Param("roundId") UUID roundId, @Param("status") QuestionStatus status);

    @Query("""
            SELECT COUNT(q) FROM Question q
            JOIN com.mathverse.round.RoundQuestion rq ON rq.question = q
            WHERE rq.round.id = :roundId AND q.status = :status
            """)
    long countByRoundIdAndStatus(@Param("roundId") UUID roundId, @Param("status") QuestionStatus status);

    List<Question> findByQuestionScope(QuestionScope questionScope);

    List<Question> findByQuestionScopeAndStatus(QuestionScope questionScope, QuestionStatus status);

    @Query("""
            SELECT q FROM Question q
            JOIN com.mathverse.round.RoundQuestion rq ON rq.question = q
            WHERE rq.round.id = :roundId AND q.status = :status AND q.questionScope = :questionScope
            """)
    List<Question> findByRoundIdAndStatusAndQuestionScope(
            @Param("roundId") UUID roundId,
            @Param("status") QuestionStatus status,
            @Param("questionScope") QuestionScope questionScope);

    /** Row-level {@code PESSIMISTIC_WRITE} lock for question lifecycle transitions. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT q FROM Question q WHERE q.id = :id")
    Optional<Question> findByIdForUpdate(@Param("id") UUID id);

    /** Questions whose optional media references the given exact URL. */
    List<Question> findByMediaUrl(String mediaUrl);
}
