package com.mathverse.round;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoundQuestionRepository extends JpaRepository<RoundQuestion, UUID> {

    List<RoundQuestion> findByRoundId(UUID roundId);

    Optional<RoundQuestion> findByRoundIdAndQuestionId(UUID roundId, UUID questionId);

    boolean existsByRoundIdAndQuestionId(UUID roundId, UUID questionId);

    /** Find all round_question assignments for a given question. */
    @Query("SELECT rq FROM RoundQuestion rq WHERE rq.question.id = :questionId")
    List<RoundQuestion> findByQuestionId(UUID questionId);
}
