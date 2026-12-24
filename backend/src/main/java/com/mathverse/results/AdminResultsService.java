package com.mathverse.results;

import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.leaderboard.AdminLeaderboardEntry;
import com.mathverse.leaderboard.AdminLeaderboardService;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.round.Round;
import com.mathverse.round.RoundQuestion;
import com.mathverse.round.RoundQuestionRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.submission.Submission;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakParticipantRepository;
import com.mathverse.superover.TieBreakQuestionRepository;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.team.Team;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Dedicated, competition/round/team-scoped read model for the Admin Results
 * Dashboard.
 *
 * <p>All ranking, cumulative score aggregation and qualification status come
 * from the existing Admin leaderboard projection (which reuses
 * {@link com.mathverse.leaderboard.LeaderboardService#getLeaderboard(UUID)})
 * so the approved equal-rank rule and persisted qualification records are
 * preserved unchanged. Super Over is exposed only in its own separate section
 * and never contributes to round or cumulative scores.</p>
 *
 * <p>Question-wise breakdown, selected/correct options, correctness and
 * awarded points are returned only when the round is CLOSED (or in a later
 * closed results state). Before that, {@link #getTeamRoundDetail} rejects the
 * request before reading any question, option or submission rows.</p>
 */
@Service
public class AdminResultsService {

    private final CompetitionRepository competitionRepository;
    private final RoundRepository roundRepository;
    private final RoundScoreRepository roundScoreRepository;
    private final RoundQuestionRepository roundQuestionRepository;
    private final QuestionOptionRepository questionOptionRepository;
    private final SubmissionRepository submissionRepository;
    private final AdminLeaderboardService adminLeaderboardService;
    private final TieBreakRepository tieBreakRepository;
    private final TieBreakParticipantRepository tieBreakParticipantRepository;
    private final TieBreakQuestionRepository tieBreakQuestionRepository;

    public AdminResultsService(
            CompetitionRepository competitionRepository,
            RoundRepository roundRepository,
            RoundScoreRepository roundScoreRepository,
            RoundQuestionRepository roundQuestionRepository,
            QuestionOptionRepository questionOptionRepository,
            SubmissionRepository submissionRepository,
            AdminLeaderboardService adminLeaderboardService,
            TieBreakRepository tieBreakRepository,
            TieBreakParticipantRepository tieBreakParticipantRepository,
            TieBreakQuestionRepository tieBreakQuestionRepository
    ) {
        this.competitionRepository = competitionRepository;
        this.roundRepository = roundRepository;
        this.roundScoreRepository = roundScoreRepository;
        this.roundQuestionRepository = roundQuestionRepository;
        this.questionOptionRepository = questionOptionRepository;
        this.submissionRepository = submissionRepository;
        this.adminLeaderboardService = adminLeaderboardService;
        this.tieBreakRepository = tieBreakRepository;
        this.tieBreakParticipantRepository = tieBreakParticipantRepository;
        this.tieBreakQuestionRepository = tieBreakQuestionRepository;
    }

    /**
     * Competition overview: rounds, cumulative standings and separate Super
     * Over results. Intentionally excludes questions, options, submissions and
     * the full competition details payload.
     */
    @Transactional(readOnly = true)
    public AdminCompetitionResultsView getCompetitionOverview(UUID competitionId) {
        Competition competition = requireCompetition(competitionId);
        UUID scopedCompetitionId = competition.getId();

        List<AdminCompetitionResultsView.RoundSummary> rounds = new ArrayList<>();
        for (Round round : roundRepository.findByCompetitionIdOrderByRoundNumberAsc(scopedCompetitionId)) {
            rounds.add(new AdminCompetitionResultsView.RoundSummary(
                    round.getId(),
                    round.getRoundNumber() == null ? 0 : round.getRoundNumber().intValue(),
                    round.getRoundName(),
                    round.getStatus(),
                    round.getClosedAt(),
                    round.getResultsVerifiedAt(),
                    round.getResultsPublishedAt(),
                    isRoundClosed(round.getStatus())
            ));
        }

        List<AdminCompetitionResultsView.Standing> standings = new ArrayList<>();
        for (AdminLeaderboardEntry entry : adminLeaderboardService.getAdminLeaderboard(scopedCompetitionId)) {
            standings.add(new AdminCompetitionResultsView.Standing(
                    entry.teamId(),
                    entry.teamName(),
                    entry.cumulativePoints(),
                    entry.rank(),
                    entry.qualificationStatus(),
                    entry.qualificationThreshold()
            ));
        }

        List<AdminCompetitionResultsView.SuperOverResult> superOver = new ArrayList<>();
        for (TieBreak tieBreak : tieBreakRepository.findByCompetitionId(scopedCompetitionId)) {
            Team winner = tieBreak.getWinnerTeam();
            superOver.add(new AdminCompetitionResultsView.SuperOverResult(
                    tieBreak.getId(),
                    tieBreak.getStatus() == null ? null : tieBreak.getStatus().name(),
                    winner == null ? null : winner.getId(),
                    winner == null ? null : winner.getTeamName(),
                    tieBreakParticipantRepository.findByTieBreakId(tieBreak.getId()).size(),
                    (int) tieBreakQuestionRepository.countByTieBreakId(tieBreak.getId()),
                    tieBreak.getStartedAt(),
                    tieBreak.getDeadlineAt(),
                    tieBreak.getClosedAt(),
                    tieBreak.getResolutionNote()
            ));
        }

        return new AdminCompetitionResultsView(
                scopedCompetitionId,
                competition.getName(),
                competition.getStatus(),
                Boolean.TRUE.equals(competition.getGlobalPaused()),
                rounds,
                standings,
                superOver
        );
    }

    /**
     * Scoped round results: per-team round aggregates with equal-points-equal-
     * rank semantics plus the existing cumulative standing and qualification
     * record for the same competition.
     */
    @Transactional(readOnly = true)
    public AdminRoundResultsView getRoundResults(UUID competitionId, UUID roundId) {
        requireCompetition(competitionId);
        Round round = requireRoundInCompetition(roundId, competitionId);

        Map<UUID, AdminLeaderboardEntry> standingsByTeam = new HashMap<>();
        for (AdminLeaderboardEntry entry : adminLeaderboardService.getAdminLeaderboard(competitionId)) {
            if (entry.teamId() != null) {
                standingsByTeam.put(entry.teamId(), entry);
            }
        }

        List<RoundScore> scores = sortedScores(
                roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round.getId()));
        Map<UUID, Integer> ranksByTeam = rankScores(scores);

        List<AdminRoundResultsView.TeamScore> teams = new ArrayList<>(scores.size());
        for (RoundScore score : scores) {
            Team team = score.getTeam();
            UUID teamId = team == null ? null : team.getId();
            AdminLeaderboardEntry standing = teamId == null ? null : standingsByTeam.get(teamId);
            teams.add(new AdminRoundResultsView.TeamScore(
                    teamId,
                    team == null ? null : team.getTeamName(),
                    intValue(score.getTotalPoints()),
                    intValue(score.getCorrectAnswers()),
                    intValue(score.getSubmittedAnswers()),
                    teamId == null ? 0 : ranksByTeam.getOrDefault(teamId, 0),
                    standing == null ? null : standing.cumulativePoints(),
                    standing == null ? null : standing.rank(),
                    standing == null ? AdminLeaderboardService.QUALIFICATION_STATUS_NOT_APPLICABLE
                            : standing.qualificationStatus(),
                    standing == null ? null : standing.qualificationThreshold()
            ));
        }

        return new AdminRoundResultsView(
                competitionId,
                round.getId(),
                round.getRoundNumber() == null ? 0 : round.getRoundNumber().intValue(),
                round.getRoundName(),
                round.getStatus(),
                round.getClosedAt(),
                round.getResultsVerifiedAt(),
                round.getResultsPublishedAt(),
                isRoundClosed(round.getStatus()),
                teams
        );
    }

    /**
     * Question-wise breakdown for one team in one round. Gated on the round
     * being closed: question text, options (selected and correct), correctness,
     * awarded points and submission times are never read or returned before
     * that point.
     */
    @Transactional(readOnly = true)
    public AdminTeamRoundDetailView getTeamRoundDetail(
            UUID competitionId,
            UUID roundId,
            UUID teamId
    ) {
        requireCompetition(competitionId);
        Round round = requireRoundInCompetition(roundId, competitionId);
        if (!isRoundClosed(round.getStatus())) {
            throw new InvalidStateTransitionException(
                    "Question-wise breakdown and correct answers are unavailable until the round is closed");
        }

        List<RoundScore> scores = sortedScores(
                roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round.getId()));
        RoundScore teamScore = null;
        for (RoundScore score : scores) {
            Team candidate = score.getTeam();
            if (candidate != null && teamId != null && teamId.equals(candidate.getId())) {
                teamScore = score;
                break;
            }
        }
        if (teamScore == null || teamScore.getTeam() == null) {
            throw new ResourceNotFoundException("Team is not part of this round");
        }

        Team team = teamScore.getTeam();
        Map<UUID, Integer> ranksByTeam = rankScores(scores);
        Integer roundRank = teamId == null ? null : ranksByTeam.get(teamId);

        List<Submission> submissions = submissionRepository.findByRoundIdAndTeamId(roundId, teamId);
        Map<UUID, Submission> submissionByQuestionId = new HashMap<>();
        for (Submission submission : submissions) {
            Question question = submission.getQuestion();
            if (question != null && question.getId() != null) {
                submissionByQuestionId.put(question.getId(), submission);
            }
        }

        List<RoundQuestion> assignments = new ArrayList<>(roundQuestionRepository.findByRoundId(roundId));
        assignments.sort(Comparator
                .comparing(RoundQuestion::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(rq -> rq.getQuestion() == null ? null : rq.getQuestion().getId(),
                        Comparator.nullsLast(Comparator.naturalOrder())));

        List<AdminTeamRoundDetailView.QuestionResult> questions = new ArrayList<>();
        for (RoundQuestion assignment : assignments) {
            Question question = assignment.getQuestion();
            if (question == null || question.getId() == null) {
                continue;
            }

            List<QuestionOption> options =
                    questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(question.getId());
            QuestionOption correctOption = null;
            for (QuestionOption option : options) {
                if (Boolean.TRUE.equals(option.getIsCorrect())) {
                    correctOption = option;
                    break;
                }
            }

            Submission submission = submissionByQuestionId.get(question.getId());
            QuestionOption selectedOption = submission == null ? null : submission.getSelectedOption();
            AdminTeamRoundDetailView.OptionView selectedView = toOptionView(selectedOption);

            String status;
            if (submission == null) {
                status = "UNANSWERED";
            } else if (Boolean.TRUE.equals(submission.getIsCorrect())) {
                status = "CORRECT";
            } else {
                status = "INCORRECT";
            }

            questions.add(new AdminTeamRoundDetailView.QuestionResult(
                    question.getId(),
                    question.getQuestionText(),
                    question.getDifficulty() == null ? null : question.getDifficulty().name(),
                    question.getContentFormat() == null ? null : question.getContentFormat().name(),
                    question.getMediaUrl(),
                    question.getMediaAltText(),
                    intValue(question.getPoints()),
                    selectedView,
                    toOptionView(correctOption),
                    status,
                    submission == null ? 0 : intValue(submission.getPointsAwarded()),
                    submission == null ? null : submission.getSubmittedAt()
            ));
        }

        return new AdminTeamRoundDetailView(
                competitionId,
                round.getId(),
                round.getRoundNumber() == null ? 0 : round.getRoundNumber().intValue(),
                round.getRoundName(),
                round.getStatus(),
                team.getId(),
                team.getTeamName(),
                intValue(teamScore.getTotalPoints()),
                intValue(teamScore.getCorrectAnswers()),
                intValue(teamScore.getSubmittedAnswers()),
                roundRank,
                questions
        );
    }

    /**
     * A round is closed once the lifecycle leaves ACTIVE/PAUSED/READY and enters
     * ROUND_CLOSED or a later results state. Live, paused and unstarted rounds
     * never expose question-wise results.
     */
    static boolean isRoundClosed(RoundStatus status) {
        return status == RoundStatus.ROUND_CLOSED
                || status == RoundStatus.RESULTS_PENDING
                || status == RoundStatus.RESULTS_VERIFIED
                || status == RoundStatus.RESULTS_PUBLISHED;
    }

    private Competition requireCompetition(UUID competitionId) {
        if (competitionId == null) {
            throw new ResourceNotFoundException("Competition not found");
        }
        return competitionRepository.findById(competitionId)
                .orElseThrow(() -> new ResourceNotFoundException("Competition not found: " + competitionId));
    }

    private Round requireRoundInCompetition(UUID roundId, UUID competitionId) {
        if (roundId == null || competitionId == null) {
            throw new ResourceNotFoundException("Round not found");
        }
        Round round = roundRepository.findById(roundId)
                .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId));
        if (round.getCompetition() == null
                || !competitionId.equals(round.getCompetition().getId())) {
            throw new ResourceNotFoundException("Round not found: " + roundId);
        }
        return round;
    }

    private static List<RoundScore> sortedScores(List<RoundScore> scores) {
        List<RoundScore> sorted = new ArrayList<>(scores == null ? List.of() : scores);
        sorted.sort((left, right) -> {
            int points = Integer.compare(intValue(right.getTotalPoints()), intValue(left.getTotalPoints()));
            if (points != 0) {
                return points;
            }
            String leftName = left.getTeam() == null ? null : left.getTeam().getTeamName();
            String rightName = right.getTeam() == null ? null : right.getTeam().getTeamName();
            int name = Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER).compare(leftName, rightName);
            if (name != 0) {
                return name;
            }
            UUID leftId = left.getTeam() == null ? null : left.getTeam().getId();
            UUID rightId = right.getTeam() == null ? null : right.getTeam().getId();
            return Comparator.nullsLast(Comparator.<UUID>naturalOrder()).compare(leftId, rightId);
        });
        return sorted;
    }

    /**
     * Competition ranking (1,2,2,4) by round points only; equal points share a
     * rank. This mirrors the approved equal-rank rule without adding a speed or
     * correct-answer tie-breaker.
     */
    private static Map<UUID, Integer> rankScores(List<RoundScore> sortedScores) {
        Map<UUID, Integer> ranks = new HashMap<>();
        Integer previousPoints = null;
        int currentRank = 0;
        for (int index = 0; index < sortedScores.size(); index++) {
            RoundScore score = sortedScores.get(index);
            int points = intValue(score.getTotalPoints());
            if (previousPoints == null || previousPoints != points) {
                currentRank = index + 1;
            }
            Team team = score.getTeam();
            if (team != null && team.getId() != null) {
                ranks.putIfAbsent(team.getId(), currentRank);
            }
            previousPoints = points;
        }
        return ranks;
    }

    private static AdminTeamRoundDetailView.OptionView toOptionView(QuestionOption option) {
        if (option == null) {
            return null;
        }
        return new AdminTeamRoundDetailView.OptionView(
                option.getId(),
                option.getOptionLabel() == null ? null : option.getOptionLabel().name(),
                option.getOptionText(),
                option.getContentFormat() == null ? null : option.getContentFormat().name(),
                option.getMediaUrl(),
                option.getMediaAltText()
        );
    }

    private static int intValue(Integer value) {
        return value == null ? 0 : value;
    }
}
