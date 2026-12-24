package com.mathverse.competition;

import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.leaderboard.LeaderboardEntry;
import com.mathverse.leaderboard.LeaderboardService;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.qualification.FinalizationSource;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.round.Round;
import com.mathverse.round.RoundQuestion;
import com.mathverse.round.RoundQuestionRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.submission.Submission;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakParticipantRepository;
import com.mathverse.superover.TieBreakQuestionRepository;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Competition-scoped historical + current details. Never mixes records across
 * competitions; shared team/question master records are shown only insofar as
 * they participate in or are assigned to this competition.
 */
@Service
public class CompetitionDetailsService {

    private final CompetitionRepository competitionRepository;
    private final RoundRepository roundRepository;
    private final RoundQuestionRepository roundQuestionRepository;
    private final QuestionOptionRepository questionOptionRepository;
    private final CompetitionTeamRepository competitionTeamRepository;
    private final TeamRepository teamRepository;
    private final SubmissionRepository submissionRepository;
    private final RoundScoreRepository roundScoreRepository;
    private final QualificationRepository qualificationRepository;
    private final LeaderboardService leaderboardService;
    private final TieBreakRepository tieBreakRepository;
    private final TieBreakQuestionRepository tieBreakQuestionRepository;
    private final TieBreakParticipantRepository tieBreakParticipantRepository;

    public CompetitionDetailsService(
            CompetitionRepository competitionRepository,
            RoundRepository roundRepository,
            RoundQuestionRepository roundQuestionRepository,
            QuestionOptionRepository questionOptionRepository,
            CompetitionTeamRepository competitionTeamRepository,
            TeamRepository teamRepository,
            SubmissionRepository submissionRepository,
            RoundScoreRepository roundScoreRepository,
            QualificationRepository qualificationRepository,
            LeaderboardService leaderboardService,
            TieBreakRepository tieBreakRepository,
            TieBreakQuestionRepository tieBreakQuestionRepository,
            TieBreakParticipantRepository tieBreakParticipantRepository
    ) {
        this.competitionRepository = competitionRepository;
        this.roundRepository = roundRepository;
        this.roundQuestionRepository = roundQuestionRepository;
        this.questionOptionRepository = questionOptionRepository;
        this.competitionTeamRepository = competitionTeamRepository;
        this.teamRepository = teamRepository;
        this.submissionRepository = submissionRepository;
        this.roundScoreRepository = roundScoreRepository;
        this.qualificationRepository = qualificationRepository;
        this.leaderboardService = leaderboardService;
        this.tieBreakRepository = tieBreakRepository;
        this.tieBreakQuestionRepository = tieBreakQuestionRepository;
        this.tieBreakParticipantRepository = tieBreakParticipantRepository;
    }

    @Transactional(readOnly = true)
    public CompetitionDetailsView getDetails(UUID competitionId) {
        if (competitionId == null) {
            throw new ResourceNotFoundException("Competition not found");
        }
        Competition competition = competitionRepository.findById(competitionId)
                .orElseThrow(() -> new ResourceNotFoundException("Competition not found: " + competitionId));
        UUID cid = competition.getId();

        List<Round> rounds = roundRepository.findByCompetitionIdOrderByRoundNumberAsc(cid);
        Map<UUID, Round> roundById = new HashMap<>();
        Map<UUID, Team> teamsById = new HashMap<>();
        Map<UUID, String> teamNames = new HashMap<>();

        // Teams explicitly in this competition.
        List<CompetitionDetailsView.TeamView> teams = new ArrayList<>();
        for (CompetitionTeam membership : competitionTeamRepository.findByCompetitionId(cid)) {
            Team team = membership.getTeam();
            if (team == null) {
                continue;
            }
            teamsById.put(team.getId(), team);
            teamNames.put(team.getId(), team.getTeamName());
            teams.add(new CompetitionDetailsView.TeamView(
                    team.getId(), team.getTeamName(), team.getTeamLoginId(),
                    team.getStatus() == null ? null : team.getStatus().name()));
        }
        teams.sort(Comparator.comparing(CompetitionDetailsView.TeamView::teamName,
                Comparator.nullsLast(Comparator.naturalOrder())));

        // Ensure every submission team name is resolvable (submissions imply membership).
        List<Submission> submissions = submissionRepository.findByCompetitionId(cid);
        for (Submission submission : submissions) {
            Team team = submission.getTeam();
            if (team != null && team.getId() != null) {
                teamsById.putIfAbsent(team.getId(), team);
                teamNames.putIfAbsent(team.getId(), team.getTeamName());
            }
        }

        // Questions assigned per round + per-competition question list.
        Map<UUID, List<CompetitionDetailsView.QuestionView>> questionsByRound = new HashMap<>();
        List<CompetitionDetailsView.QuestionView> allQuestions = new ArrayList<>();
        for (Round round : rounds) {
            roundById.put(round.getId(), round);
            List<CompetitionDetailsView.QuestionView> roundQuestions = new ArrayList<>();
            List<RoundQuestion> assignments = roundQuestionRepository.findByRoundId(round.getId());
            assignments.sort(Comparator.comparing(RoundQuestion::getCreatedAt,
                    Comparator.nullsLast(Comparator.naturalOrder())));
            for (RoundQuestion assignment : assignments) {
                Question question = assignment.getQuestion();
                if (question == null) {
                    continue;
                }
                CompetitionDetailsView.QuestionView view = toQuestionView(question, round);
                roundQuestions.add(view);
                allQuestions.add(view);
            }
            questionsByRound.put(round.getId(), roundQuestions);
        }

        // Scores per round + team.
        List<CompetitionDetailsView.ScoreView> scores = new ArrayList<>();
        Map<UUID, List<CompetitionDetailsView.ScoreView>> scoresByRound = new HashMap<>();
        for (Round round : rounds) {
            int roundNumber = round.getRoundNumber() == null ? 0 : round.getRoundNumber();
            List<CompetitionDetailsView.ScoreView> roundScores = new ArrayList<>();
            for (RoundScore score : roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round.getId())) {
                UUID teamId = score.getTeam() == null ? null : score.getTeam().getId();
                CompetitionDetailsView.ScoreView view = new CompetitionDetailsView.ScoreView(
                        round.getId(),
                        roundNumber,
                        teamId,
                        teamId == null ? null : teamNames.getOrDefault(teamId, ""),
                        score.getTotalPoints() == null ? 0 : score.getTotalPoints(),
                        score.getCorrectAnswers() == null ? 0 : score.getCorrectAnswers(),
                        score.getSubmittedAnswers() == null ? 0 : score.getSubmittedAnswers()
                );
                roundScores.add(view);
                scores.add(view);
            }
            scoresByRound.put(round.getId(), roundScores);
        }

        // Submissions (main + Super Over) in this competition only.
        List<CompetitionDetailsView.SubmissionView> submissionViews = new ArrayList<>();
        for (Submission submission : submissions) {
            UUID teamId = submission.getTeam() == null ? null : submission.getTeam().getId();
            UUID roundId = submission.getRound() == null ? null : submission.getRound().getId();
            UUID questionId = submission.getQuestion() == null ? null : submission.getQuestion().getId();
            UUID selectedOptionId = submission.getSelectedOption() == null ? null : submission.getSelectedOption().getId();
            UUID tieBreakQuestionId = submission.getTieBreakQuestion() == null
                    ? null : submission.getTieBreakQuestion().getId();
            submissionViews.add(new CompetitionDetailsView.SubmissionView(
                    submission.getId(),
                    teamId,
                    teamId == null ? null : teamNames.getOrDefault(teamId, ""),
                    roundId,
                    questionId,
                    tieBreakQuestionId,
                    selectedOptionId,
                    submission.getSubmittedAt(),
                    Boolean.TRUE.equals(submission.getIsCorrect()),
                    submission.getPointsAwarded() == null ? 0 : submission.getPointsAwarded(),
                    roundId != null ? "MAIN" : "SUPER_OVER"
            ));
        }
        submissionViews.sort(Comparator.comparing(CompetitionDetailsView.SubmissionView::submittedAt,
                Comparator.nullsLast(Comparator.naturalOrder())));

        // Qualifications in this competition.
        List<CompetitionDetailsView.QualificationView> qualifications = new ArrayList<>();
        for (Round round : rounds) {
            int roundNumber = round.getRoundNumber() == null ? 0 : round.getRoundNumber();
            // Fetch all qualifications for the round; repo only offers per-round + qualified.
            List<Qualification> roundQualifications = qualificationRepository.findByRoundIdAndQualified(round.getId(), true);
            List<Qualification> eliminated = qualificationRepository.findByRoundIdAndQualified(round.getId(), false);
            List<Qualification> combined = new ArrayList<>(roundQualifications);
            combined.addAll(eliminated);
            for (Qualification qualification : combined) {
                UUID teamId = qualification.getTeam() == null ? null : qualification.getTeam().getId();
                qualifications.add(new CompetitionDetailsView.QualificationView(
                        round.getId(),
                        roundNumber,
                        teamId,
                        teamId == null ? null : teamNames.getOrDefault(teamId, ""),
                        qualification.getCumulativePoints() == null ? 0 : qualification.getCumulativePoints(),
                        qualification.getRequiredPoints() == null ? 0 : qualification.getRequiredPoints(),
                        Boolean.TRUE.equals(qualification.getQualified()),
                        qualification.getVerifiedAt(),
                        qualification.getFinalizationSource() == null ? null : qualification.getFinalizationSource().name()
                ));
            }
        }

        // Leaderboard for THIS competition only.
        List<CompetitionDetailsView.LeaderboardView> leaderboard = new ArrayList<>();
        for (LeaderboardEntry entry : leaderboardService.getLeaderboard(cid)) {
            leaderboard.add(new CompetitionDetailsView.LeaderboardView(
                    entry.teamId(), entry.teamName(), entry.cumulativePoints(), entry.rank()));
        }

        // Super Over records (where applicable).
        List<CompetitionDetailsView.SuperOverView> superOver = new ArrayList<>();
        for (TieBreak tieBreak : tieBreakRepository.findByCompetitionId(cid)) {
            UUID winnerId = tieBreak.getWinnerTeam() == null ? null : tieBreak.getWinnerTeam().getId();
            String winnerName = winnerId == null ? null : teamNames.getOrDefault(winnerId,
                    tieBreak.getWinnerTeam() == null ? null : tieBreak.getWinnerTeam().getTeamName());
            int questionCount = (int) tieBreakQuestionRepository.countByTieBreakId(tieBreak.getId());
            int participantCount = tieBreakParticipantRepository.findByTieBreakId(tieBreak.getId()).size();
            superOver.add(new CompetitionDetailsView.SuperOverView(
                    tieBreak.getId(),
                    tieBreak.getStatus() == null ? null : tieBreak.getStatus().name(),
                    winnerId,
                    winnerName,
                    participantCount,
                    questionCount,
                    tieBreak.getStartedAt(),
                    tieBreak.getDeadlineAt(),
                    tieBreak.getClosedAt(),
                    tieBreak.getResolutionNote()
            ));
        }

        // Rounds with per-round questions + scores.
        List<CompetitionDetailsView.RoundView> roundViews = new ArrayList<>();
        for (Round round : rounds) {
            int roundNumber = round.getRoundNumber() == null ? 0 : round.getRoundNumber();
            roundViews.add(new CompetitionDetailsView.RoundView(
                    round.getId(),
                    roundNumber,
                    round.getRoundName(),
                    round.getStatus() == null ? null : round.getStatus().name(),
                    round.getDurationSeconds() == null ? 0 : round.getDurationSeconds(),
                    round.getStartedAt(),
                    round.getDeadlineAt(),
                    round.getClosedAt(),
                    round.getResultsVerifiedAt(),
                    round.getResultsPublishedAt(),
                    questionsByRound.getOrDefault(round.getId(), List.of()),
                    scoresByRound.getOrDefault(round.getId(), List.of())
            ));
        }

        List<String> validationNotes = new ArrayList<>();
        if (competition.getStatus() == CompetitionStatus.ARCHIVED) {
            validationNotes.add("Archived competition; read-only historical view.");
        } else if (competition.getStatus() == CompetitionStatus.COMPLETED) {
            validationNotes.add("Completed competition; historical results preserved.");
        }

        return new CompetitionDetailsView(
                cid,
                competition.getName(),
                competition.getStatus() == null ? null : competition.getStatus().name(),
                Boolean.TRUE.equals(competition.getGlobalPaused()),
                competition.getCreatedAt(),
                competition.getUpdatedAt(),
                roundViews,
                teams,
                allQuestions,
                submissionViews,
                scores,
                leaderboard,
                qualifications,
                superOver,
                teams.size(),
                allQuestions.size(),
                validationNotes
        );
    }

    private CompetitionDetailsView.QuestionView toQuestionView(Question question, Round round) {
        List<CompetitionDetailsView.OptionView> options = new ArrayList<>();
        for (QuestionOption option : questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(question.getId())) {
            options.add(new CompetitionDetailsView.OptionView(
                    option.getId(),
                    option.getOptionLabel() == null ? null : option.getOptionLabel().name(),
                    option.getOptionText(),
                    Boolean.TRUE.equals(option.getIsCorrect())
            ));
        }
        return new CompetitionDetailsView.QuestionView(
                question.getId(),
                round == null ? null : round.getId(),
                round == null || round.getRoundNumber() == null ? null : round.getRoundNumber().intValue(),
                round == null ? null : round.getRoundName(),
                question.getQuestionScope() == null ? null : question.getQuestionScope().name(),
                question.getQuestionText(),
                question.getDifficulty() == null ? null : question.getDifficulty().name(),
                question.getPoints() == null ? 0 : question.getPoints(),
                question.getStatus() == null ? null : question.getStatus().name(),
                question.getContentFormat() == null ? null : question.getContentFormat().name(),
                question.getMediaUrl(),
                question.getMediaAltText(),
                question.getExplanation(),
                options
        );
    }
}
