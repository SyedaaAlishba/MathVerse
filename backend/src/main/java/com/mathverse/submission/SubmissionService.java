package com.mathverse.submission;

import com.mathverse.common.ConflictException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionStatus;
import com.mathverse.question.TeamQuestionView;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundQuestionRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.scoring.ScoreEvent;
import com.mathverse.scoring.ScoreEventRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class SubmissionService {

    private final SubmissionRepository submissionRepository;
    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository questionOptionRepository;
    private final RoundRepository roundRepository;
    private final TeamRepository teamRepository;
    private final ScoreEventRepository scoreEventRepository;
    private final RoundScoreRepository roundScoreRepository;
    private final RoundParticipationRepository roundParticipationRepository;
    private final RoundQuestionRepository roundQuestionRepository;
    private final QuestionService questionService;

    public SubmissionService(
            SubmissionRepository submissionRepository,
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            RoundRepository roundRepository,
            TeamRepository teamRepository,
            ScoreEventRepository scoreEventRepository,
            RoundScoreRepository roundScoreRepository,
            RoundParticipationRepository roundParticipationRepository,
            RoundQuestionRepository roundQuestionRepository,
            QuestionService questionService
    ) {
        this.submissionRepository = submissionRepository;
        this.questionRepository = questionRepository;
        this.questionOptionRepository = questionOptionRepository;
        this.roundRepository = roundRepository;
        this.teamRepository = teamRepository;
        this.scoreEventRepository = scoreEventRepository;
        this.roundScoreRepository = roundScoreRepository;
        this.roundParticipationRepository = roundParticipationRepository;
        this.roundQuestionRepository = roundQuestionRepository;
        this.questionService = questionService;
    }

    /**
     * Retrieve team-safe PUBLISHED questions only for a round this active team may access.
     * Team identity always comes from the authenticated principal; round participation,
     * eligibility, and competition relationships are checked server-side.
     */
    @Transactional(readOnly = true)
    public List<TeamQuestionView> getPublishedQuestionsForRound(UUID roundId, UUID teamId) {
        if (roundId == null) {
            throw new InvalidRequestException("roundId is required");
        }
        if (teamId == null) {
            throw new InvalidRequestException("teamId is required");
        }
        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new ForbiddenOperationException("Only active teams may view round questions"));
        if (team.getStatus() != TeamStatus.ACTIVE) {
            throw new ForbiddenOperationException("Only active teams may view round questions");
        }
        Round round = roundRepository.findById(roundId)
                .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId));
        validateTeamEligibility(teamId, roundId, round);
        requireCompetitionOpen(round);
        return questionService.getPublishedQuestionsForTeam(roundId);
    }

    /**
     * Return only this eligible team's accepted answer selections for a round.
     * Team identity comes from the authenticated principal at the controller;
     * correctness and scoring columns are deliberately not projected.
     */
    @Transactional(readOnly = true)
    public List<TeamAcceptedSubmissionView> getAcceptedSubmissionsForRound(UUID roundId, UUID teamId) {
        if (roundId == null) {
            throw new InvalidRequestException("roundId is required");
        }
        if (teamId == null) {
            throw new InvalidRequestException("teamId is required");
        }
        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new ForbiddenOperationException("Only active teams may view submissions"));
        if (team.getStatus() != TeamStatus.ACTIVE) {
            throw new ForbiddenOperationException("Only active teams may view submissions");
        }
        Round round = roundRepository.findById(roundId)
                .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId));
        validateTeamEligibility(teamId, roundId, round);
        requireCompetitionOpen(round);

        return submissionRepository.findByRoundIdAndTeamId(roundId, teamId).stream()
                .filter(submission -> submission.getQuestion() != null
                        && submission.getSelectedOption() != null)
                .map(submission -> new TeamAcceptedSubmissionView(
                        submission.getQuestion().getId(),
                        submission.getSelectedOption().getId(),
                        "ACCEPTED"))
                .toList();
    }

    /**
     * Team submits an answer to a published question.
     * <p>
     * Accepted retries are resolved before rejecting current pause, closure, or
     * deadline state. Retrying the original selected option returns the original
     * accepted submission; retrying a different option conflicts. Only one final
     * answer per (team, question, competition) is allowed. Server time authoritative
     * for deadline checks. Correctness and points are determined server-side only;
     * never client-supplied. New submissions require an ACTIVE, eligible team,
     * an ACTIVE, unpaused round before its shared deadline, and matching
     * round/question/competition relationships.
     */
    @Transactional
    public SubmissionResult acceptSubmission(
            UUID teamId,
            UUID roundId,
            UUID questionId,
            UUID selectedOptionId
    ) {
        if (selectedOptionId == null) {
            throw new InvalidRequestException("selectedOptionId is required");
        }
        if (teamId == null) {
            throw new InvalidRequestException("teamId is required");
        }
        if (roundId == null) {
            throw new InvalidRequestException("roundId is required");
        }
        if (questionId == null) {
            throw new InvalidRequestException("questionId is required");
        }

        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("Team not found: " + teamId));
        if (team.getStatus() != TeamStatus.ACTIVE) {
            throw new ForbiddenOperationException("Only active teams may submit");
        }

        Question question = questionRepository.findById(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found: " + questionId));

        // Pessimistic lock to prevent concurrent submissions for the same (team, question)
        // Lock using round's write lock to serialize access per round. Re-read
        // shared round state under the lock so pause/closure/deadline checks use
        // the latest committed values.
        roundRepository.acquireRoundWriteLock();
        Round round = roundRepository.findByIdForUpdate(roundId)
                .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId));

        validateRoundQuestionMatch(roundId, questionId, round, question);

        // Scoping: round submissions apply to MAIN-scope questions only. SUPER_OVER
        // answers flow through a separate path and must never affect main-round
        // score events or round scores (enforced by DB triggers as well).
        if (question.getQuestionScope() != QuestionScope.MAIN) {
            throw new InvalidStateTransitionException(
                    "Only main-round questions can be answered in a round; question scope: " + question.getQuestionScope());
        }

        validateTeamEligibility(teamId, roundId, round);

        // Accepted retries are checked before rejecting current pause, closure,
        // or deadline. The database unique constraint remains authoritative.
        // Dedupe is scoped by competition (matches uq_submissions_team_question_competition),
        // not by round, so the same question assigned in another round of the same
        // competition returns a clean accepted/conflict response instead of a raw DB error.
        Competition competition = round.getCompetition();
        UUID competitionId = competition == null ? null : competition.getId();
        if (competitionId == null) {
            throw new InvalidStateTransitionException("Round competition is required");
        }
        Optional<Submission> existingSubmission =
                submissionRepository.findByCompetitionIdAndTeamIdAndQuestionId(competitionId, teamId, questionId);
        if (existingSubmission.isPresent()) {
            return acceptedRetry(existingSubmission.get(), questionId, selectedOptionId);
        }

        if (isCompetitionClosed(competition)) {
            throw new InvalidStateTransitionException("The competition has ended; no further submissions are accepted");
        }

        // Round status: only new submissions require an ACTIVE round.
        if (round.getStatus() != RoundStatus.ACTIVE) {
            throw new InvalidStateTransitionException("Submissions only accepted when round is ACTIVE; current status: " + round.getStatus());
        }

        // Global pause enforcement: reject new submissions while system is paused
        if (competition != null && Boolean.TRUE.equals(competition.getGlobalPaused())) {
            throw new InvalidStateTransitionException("Submissions are rejected due to global pause");
        }

        // Shared deadline: server time is authoritative; accept only submitted_at < deadline_at.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (round.getDeadlineAt() == null || !now.isBefore(round.getDeadlineAt())) {
            throw new InvalidStateTransitionException("Submission deadline has passed");
        }

        // Only PUBLISHED questions are eligible for new submissions
        if (question.getStatus() != QuestionStatus.PUBLISHED) {
            throw new InvalidStateTransitionException("Questions must be PUBLISHED to accept submissions; current status: " + question.getStatus());
        }

        // Validate selected option belongs to this question
        QuestionOption selectedOption = questionOptionRepository.findById(selectedOptionId)
                .orElseThrow(() -> new ResourceNotFoundException("Selected option not found: " + selectedOptionId));
        if (selectedOption.getQuestion() == null
                || !question.getId().equals(selectedOption.getQuestion().getId())) {
            throw new InvalidStateTransitionException("Selected option does not belong to this question");
        }

        // Determine correctness and points server-side only
        Boolean isCorrect = selectedOption.getIsCorrect();
        Integer pointsAwarded;
        if (Boolean.TRUE.equals(isCorrect)) {
            switch (question.getDifficulty()) {
                case EASY -> pointsAwarded = 100;
                case MEDIUM -> pointsAwarded = 150;
                case HARD -> pointsAwarded = 200;
                default -> pointsAwarded = 0;
            }
        } else {
            pointsAwarded = 0;
        }

        // Persist the submission using the constructor (Submission has no public setters)
        Submission submission = new Submission(
                team,
                question,
                selectedOption,
                round,
                null,
                now,
                isCorrect,
                pointsAwarded,
                now,
                competitionId
        );

        Submission saved = submissionRepository.save(submission);

        // --- Scoring: exactly once per accepted first submission -------------
        // The duplicate/already-accepted path returns early above, so this block
        // runs exactly once per (team, question, competition). Submission persistence,
        // the score event, and the round-score upsert share this @Transactional
        // method: everything commits atomically, or nothing does.
        if (Boolean.TRUE.equals(isCorrect)) {
            // Score events only exist for correct answers (DB trigger
            // trg_score_events_validate_insert enforces points_awarded > 0).
            scoreEventRepository.save(new ScoreEvent(saved, team, round, pointsAwarded, now));
        }

        // Upsert the per (round, team) aggregate: create on first submission,
        // increment on subsequent submissions of *other* questions in the round.
        RoundScore roundScore = roundScoreRepository.findByRoundIdAndTeamId(round.getId(), team.getId())
                .orElseGet(() -> {
                    RoundScore rs = new RoundScore();
                    rs.setRound(round);
                    rs.setTeam(team);
                    rs.setTotalPoints(0);
                    rs.setCorrectAnswers(0);
                    rs.setSubmittedAnswers(0);
                    rs.setUpdatedAt(now);
                    return rs;
                });
        roundScore.setTotalPoints(intValue(roundScore.getTotalPoints()) + pointsAwarded);
        roundScore.setSubmittedAnswers(intValue(roundScore.getSubmittedAnswers()) + 1);
        if (Boolean.TRUE.equals(isCorrect)) {
            roundScore.setCorrectAnswers(intValue(roundScore.getCorrectAnswers()) + 1);
        }
        roundScore.setUpdatedAt(now);
        roundScoreRepository.save(roundScore);

        return new SubmissionResult(
                saved.getId(),
                saved.getQuestion().getId(),
                saved.getSubmittedAt(),
                false /* alreadyAccepted */
        );
    }

    private void validateRoundQuestionMatch(UUID roundId, UUID questionId, Round round, Question question) {
        if (!questionId.equals(question.getId())) {
            throw new InvalidStateTransitionException("Question ID does not match requested question");
        }
        if (round == null || round.getId() == null || !roundId.equals(round.getId())) {
            throw new InvalidStateTransitionException("Round ID does not match requested round");
        }
        if (round.getCompetition() == null || round.getCompetition().getId() == null) {
            throw new InvalidStateTransitionException("Round competition is required");
        }
        // Question master records are independent; the round_questions
        // assignment proves which questions belong to this round.
        if (!roundQuestionRepository.existsByRoundIdAndQuestionId(roundId, questionId)) {
            throw new InvalidStateTransitionException("Question does not belong to round");
        }
    }

    private void validateTeamEligibility(UUID teamId, UUID roundId, Round round) {
        RoundParticipation participation = roundParticipationRepository.findByRoundIdAndTeamId(roundId, teamId)
                .orElseThrow(() -> new ForbiddenOperationException("Team is not eligible for this round"));

        if (participation.getEligibilityStatus() != EligibilityStatus.ELIGIBLE) {
            throw new ForbiddenOperationException("Team is not eligible for this round");
        }
        if (participation.getRound() == null || !roundId.equals(participation.getRound().getId())) {
            throw new ForbiddenOperationException("Team is not eligible for this round");
        }
        if (round.getCompetition() == null || round.getCompetition().getId() == null) {
            throw new InvalidStateTransitionException("Round competition is required");
        }
        if (participation.getRound().getCompetition() == null
                || !round.getCompetition().getId().equals(participation.getRound().getCompetition().getId())) {
            throw new ForbiddenOperationException("Team is not in the correct competition");
        }
    }

    private static void requireCompetitionOpen(Round round) {
        Competition competition = round.getCompetition();
        if (competition != null && isCompetitionClosed(competition)) {
            throw new InvalidStateTransitionException("The competition has ended; no further participation is available");
        }
    }

    private static boolean isCompetitionClosed(Competition competition) {
        return competition.getStatus() == CompetitionStatus.COMPLETED
                || competition.getStatus() == CompetitionStatus.ARCHIVED
                || competition.getStatus() == CompetitionStatus.CANCELLED;
    }

    private static SubmissionResult acceptedRetry(Submission existing, UUID questionId, UUID selectedOptionId) {
        UUID existingOptionId = existing.getSelectedOption() == null ? null : existing.getSelectedOption().getId();
        if (existingOptionId == null || !selectedOptionId.equals(existingOptionId)) {
            throw new ConflictException("A different answer has already been accepted for this question");
        }

        UUID existingQuestionId = existing.getQuestion() == null ? questionId : existing.getQuestion().getId();
        return new SubmissionResult(
                existing.getId(),
                existingQuestionId == null ? questionId : existingQuestionId,
                existing.getSubmittedAt(),
                true /* alreadyAccepted */
        );
    }

    private static int intValue(Integer value) {
        return value == null ? 0 : value;
    }
}
