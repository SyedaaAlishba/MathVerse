package com.mathverse.submission;

import com.mathverse.common.AppendOnlyRepository;

import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubmissionRepository extends AppendOnlyRepository<Submission, UUID> {

    /** Round-scoped lookup; questions may recur across competitions. */
    Optional<Submission> findByRoundIdAndTeamIdAndQuestionId(UUID roundId, UUID teamId, UUID questionId);

    /** Tie-Break-scoped lookup for Super Over answers. */
    Optional<Submission> findByTieBreakQuestionIdAndTeamId(UUID tieBreakQuestionId, UUID teamId);

    /** Competition-scoped team + question check (across any context in this competition). */
    boolean existsByCompetitionIdAndTeamIdAndQuestionId(UUID competitionId, UUID teamId, UUID questionId);

    /** Competition-scoped team + question lookup. */
    Optional<Submission> findByCompetitionIdAndTeamIdAndQuestionId(UUID competitionId, UUID teamId, UUID questionId);

    /** Every accepted submission (main + Super Over) in one competition. */
    List<Submission> findByCompetitionId(UUID competitionId);

    List<Submission> findByRoundIdAndTeamId(UUID roundId, UUID teamId);

    List<Submission> findByRoundId(UUID roundId);

    List<Submission> findByTieBreakQuestionIdOrderBySubmittedAtAsc(UUID tieBreakQuestionId);

    List<Submission> findByTieBreakQuestionIdAndIsCorrectTrueOrderBySubmittedAtAsc(UUID tieBreakQuestionId);

    /** Check whether any submissions exist for the given team. */
    @Query("SELECT COUNT(s) > 0 FROM Submission s WHERE s.team.id = ?1")
    boolean existsByTeamId(UUID teamId);
}