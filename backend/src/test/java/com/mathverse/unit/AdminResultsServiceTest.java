package com.mathverse.unit;

import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.leaderboard.AdminLeaderboardEntry;
import com.mathverse.leaderboard.AdminLeaderboardService;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.results.AdminCompetitionResultsView;
import com.mathverse.results.AdminResultsService;
import com.mathverse.results.AdminRoundResultsView;
import com.mathverse.results.AdminTeamRoundDetailView;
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
import com.mathverse.superover.TieBreakParticipant;
import com.mathverse.superover.TieBreakParticipantRepository;
import com.mathverse.superover.TieBreakQuestionRepository;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.superover.TieBreakStatus;
import com.mathverse.team.Team;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminResultsServiceTest {

    @Mock private CompetitionRepository competitionRepository;
    @Mock private RoundRepository roundRepository;
    @Mock private RoundScoreRepository roundScoreRepository;
    @Mock private RoundQuestionRepository roundQuestionRepository;
    @Mock private QuestionOptionRepository questionOptionRepository;
    @Mock private SubmissionRepository submissionRepository;
    @Mock private AdminLeaderboardService adminLeaderboardService;
    @Mock private TieBreakRepository tieBreakRepository;
    @Mock private TieBreakParticipantRepository tieBreakParticipantRepository;
    @Mock private TieBreakQuestionRepository tieBreakQuestionRepository;

    private AdminResultsService service;

    @BeforeEach
    void setUp() {
        service = new AdminResultsService(
                competitionRepository,
                roundRepository,
                roundScoreRepository,
                roundQuestionRepository,
                questionOptionRepository,
                submissionRepository,
                adminLeaderboardService,
                tieBreakRepository,
                tieBreakParticipantRepository,
                tieBreakQuestionRepository
        );
    }

    @Test
    void overviewKeepsStandingsQualificationAndSuperOverSeparateWithoutReadingQuestionData() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId, "MathVerse 2026", CompetitionStatus.ACTIVE, false);
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));

        Round published = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Round pending = round(competition, 2, "Algebra Arena", RoundStatus.RESULTS_PENDING);
        Round active = round(competition, 3, "Number Quest", RoundStatus.ACTIVE);
        Round paused = round(competition, 4, "Data Detectives", RoundStatus.PAUSED);
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId))
                .thenReturn(List.of(published, pending, active, paused));

        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        when(adminLeaderboardService.getAdminLeaderboard(competitionId)).thenReturn(List.of(
                new AdminLeaderboardEntry(teamA, "Team A", 2430, 1, "QUALIFIED", 2430),
                new AdminLeaderboardEntry(teamB, "Team B", 1620, 2, "ELIMINATED", 2430)
        ));

        UUID tieBreakId = UUID.randomUUID();
        Team winner = team(UUID.randomUUID(), "Team A");
        TieBreak tieBreak = org.mockito.Mockito.mock(TieBreak.class);
        when(tieBreak.getId()).thenReturn(tieBreakId);
        when(tieBreak.getStatus()).thenReturn(TieBreakStatus.COMPLETED);
        when(tieBreak.getWinnerTeam()).thenReturn(winner);
        when(tieBreak.getStartedAt()).thenReturn(Instant.parse("2026-12-09T11:00:00Z"));
        when(tieBreak.getDeadlineAt()).thenReturn(Instant.parse("2026-12-09T11:05:00Z"));
        when(tieBreak.getClosedAt()).thenReturn(Instant.parse("2026-12-09T11:05:00Z"));
        when(tieBreak.getResolutionNote()).thenReturn("Counted correctly answered questions");
        when(tieBreakRepository.findByCompetitionId(competitionId)).thenReturn(List.of(tieBreak));
        when(tieBreakParticipantRepository.findByTieBreakId(tieBreakId))
                .thenReturn(List.of(
                        org.mockito.Mockito.mock(TieBreakParticipant.class),
                        org.mockito.Mockito.mock(TieBreakParticipant.class)));
        when(tieBreakQuestionRepository.countByTieBreakId(tieBreakId)).thenReturn(5L);

        AdminCompetitionResultsView view = service.getCompetitionOverview(competitionId);

        assertThat(view.competitionId()).isEqualTo(competitionId);
        assertThat(view.competitionName()).isEqualTo("MathVerse 2026");
        assertThat(view.status()).isEqualTo(CompetitionStatus.ACTIVE);
        assertThat(view.rounds()).extracting(AdminCompetitionResultsView.RoundSummary::questionsUnlocked)
                .containsExactly(true, true, false, false);
        assertThat(view.standings()).extracting(AdminCompetitionResultsView.Standing::overallRank)
                .containsExactly(1, 2);
        assertThat(view.standings()).extracting(AdminCompetitionResultsView.Standing::cumulativePoints)
                .containsExactly(2430, 1620);
        assertThat(view.standings()).extracting(AdminCompetitionResultsView.Standing::qualificationStatus)
                .containsExactly("QUALIFIED", "ELIMINATED");
        assertThat(view.superOver()).hasSize(1);
        assertThat(view.superOver().get(0).tieBreakId()).isEqualTo(tieBreakId);
        assertThat(view.superOver().get(0).winnerTeamName()).isEqualTo("Team A");
        assertThat(view.superOver().get(0).participantCount()).isEqualTo(2);
        assertThat(view.superOver().get(0).questionCount()).isEqualTo(5);
        // Overview stays scoped: no question, answer key or submission data is loaded.
        verifyNoInteractions(roundQuestionRepository, questionOptionRepository, submissionRepository);
    }

    @Test
    void overviewTreatsAllClosedResultsStatesAsUnlockedAndReadyRoundAsLocked() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId, "History", CompetitionStatus.COMPLETED, false);
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));
        Round ready = round(competition, 1, "Mind Maze", RoundStatus.READY);
        Round closed = round(competition, 2, "Algebra Arena", RoundStatus.ROUND_CLOSED);
        Round verified = round(competition, 3, "Number Quest", RoundStatus.RESULTS_VERIFIED);
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId))
                .thenReturn(List.of(ready, closed, verified));
        when(adminLeaderboardService.getAdminLeaderboard(competitionId)).thenReturn(List.of());
        when(tieBreakRepository.findByCompetitionId(competitionId)).thenReturn(List.of());

        AdminCompetitionResultsView view = service.getCompetitionOverview(competitionId);

        assertThat(view.rounds()).extracting(AdminCompetitionResultsView.RoundSummary::questionsUnlocked)
                .containsExactly(false, true, true);
    }

    @Test
    void roundResultsUseEqualPointEqualRankAndPreserveCumulativeRankingAndQualification() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId, "MathVerse 2026", CompetitionStatus.ACTIVE, false);
        Round round = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));
        when(roundRepository.findById(round.getId())).thenReturn(Optional.of(round));

        Team teamA = team(UUID.randomUUID(), "Alpha");
        Team teamB = team(UUID.randomUUID(), "Bravo");
        Team teamC = team(UUID.randomUUID(), "Charlie");
        RoundScore scoreA = score(round, teamA, 300, 3, 4);
        RoundScore scoreB = score(round, teamB, 300, 3, 3);
        RoundScore scoreC = score(round, teamC, 100, 1, 2);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round.getId()))
                .thenReturn(List.of(scoreA, scoreB, scoreC));

        UUID teamAId = teamA.getId();
        UUID teamBId = teamB.getId();
        UUID teamCId = teamC.getId();
        when(adminLeaderboardService.getAdminLeaderboard(competitionId)).thenReturn(List.of(
                new AdminLeaderboardEntry(teamBId, "Bravo", 800, 1, "QUALIFIED", 810),
                new AdminLeaderboardEntry(teamAId, "Alpha", 700, 2, "ELIMINATED", 810),
                new AdminLeaderboardEntry(teamCId, "Charlie", 600, 3, "ELIMINATED", 810)
        ));

        AdminRoundResultsView view = service.getRoundResults(competitionId, round.getId());

        assertThat(view.questionsUnlocked()).isTrue();
        assertThat(view.roundNumber()).isEqualTo(1);
        assertThat(view.teams()).extracting(AdminRoundResultsView.TeamScore::teamName)
                .containsExactly("Alpha", "Bravo", "Charlie");
        assertThat(view.teams()).extracting(AdminRoundResultsView.TeamScore::roundRank)
                .containsExactly(1, 1, 3);
        assertThat(view.teams()).extracting(AdminRoundResultsView.TeamScore::roundPoints)
                .containsExactly(300, 300, 100);
        assertThat(view.teams()).extracting(AdminRoundResultsView.TeamScore::correctAnswers)
                .containsExactly(3, 3, 1);
        assertThat(view.teams()).extracting(AdminRoundResultsView.TeamScore::submittedAnswers)
                .containsExactly(4, 3, 2);
        assertThat(view.teams()).extracting(AdminRoundResultsView.TeamScore::cumulativePoints)
                .containsExactly(700, 800, 600);
        assertThat(view.teams()).extracting(AdminRoundResultsView.TeamScore::overallRank)
                .containsExactly(2, 1, 3);
        assertThat(view.teams()).extracting(AdminRoundResultsView.TeamScore::qualificationStatus)
                .containsExactly("ELIMINATED", "QUALIFIED", "ELIMINATED");
        assertThat(view.teams()).extracting(AdminRoundResultsView.TeamScore::qualificationThreshold)
                .containsExactly(810, 810, 810);
    }

    @Test
    void roundResultsDoNotInventCumulativeStandingForTeamMissingFromLeaderboard() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId, "MathVerse 2026", CompetitionStatus.ACTIVE, false);
        Round round = round(competition, 1, "Mind Maze", RoundStatus.ACTIVE);
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));
        when(roundRepository.findById(round.getId())).thenReturn(Optional.of(round));
        Team team = team(UUID.randomUUID(), "Inactive Team");
        RoundScore score = score(round, team, 0, 0, 0);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round.getId()))
                .thenReturn(List.of(score));
        when(adminLeaderboardService.getAdminLeaderboard(competitionId)).thenReturn(List.of());

        AdminRoundResultsView view = service.getRoundResults(competitionId, round.getId());

        assertThat(view.questionsUnlocked()).isFalse();
        AdminRoundResultsView.TeamScore row = view.teams().get(0);
        assertThat(row.cumulativePoints()).isNull();
        assertThat(row.overallRank()).isNull();
        assertThat(row.qualificationStatus()).isEqualTo("NOT_APPLICABLE");
        assertThat(row.qualificationThreshold()).isNull();
    }

    @Test
    void roundResultsRejectRoundFromAnotherCompetition() {
        UUID competitionId = UUID.randomUUID();
        UUID otherCompetitionId = UUID.randomUUID();
        Competition requested = competition(competitionId, "Requested", CompetitionStatus.ACTIVE, false);
        Competition other = competition(otherCompetitionId, "Other", CompetitionStatus.COMPLETED, false);
        Round foreignRound = round(other, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(requested));
        when(roundRepository.findById(foreignRound.getId())).thenReturn(Optional.of(foreignRound));

        assertThatThrownBy(() -> service.getRoundResults(competitionId, foreignRound.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(roundScoreRepository, adminLeaderboardService);
    }

    @ParameterizedTest
    @EnumSource(value = RoundStatus.class, names = {"READY", "ACTIVE", "PAUSED"})
    void teamRoundDetailIsRejectedBeforeTheRoundIsClosed(RoundStatus status) {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId, "MathVerse 2026", CompetitionStatus.ACTIVE, false);
        Round round = round(competition, 1, "Mind Maze", status);
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));
        when(roundRepository.findById(round.getId())).thenReturn(Optional.of(round));

        assertThatThrownBy(() -> service.getTeamRoundDetail(competitionId, round.getId(), UUID.randomUUID()))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("until the round is closed");

        verifyNoInteractions(roundScoreRepository, roundQuestionRepository, questionOptionRepository, submissionRepository);
        verify(adminLeaderboardService, never()).getAdminLeaderboard(competitionId);
    }

    @ParameterizedTest
    @EnumSource(value = RoundStatus.class, names = {
            "ROUND_CLOSED", "RESULTS_PENDING", "RESULTS_VERIFIED", "RESULTS_PUBLISHED"
    })
    void teamRoundDetailIsUnlockedForEveryClosedResultsState(RoundStatus status) {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId, "MathVerse 2026", CompetitionStatus.ACTIVE, false);
        Round round = round(competition, 1, "Mind Maze", status);
        Team team = team(UUID.randomUUID(), "Alpha");
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));
        when(roundRepository.findById(round.getId())).thenReturn(Optional.of(round));
        RoundScore score = score(round, team, 0, 0, 0);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round.getId()))
                .thenReturn(List.of(score));
        when(roundQuestionRepository.findByRoundId(round.getId())).thenReturn(List.of());
        when(submissionRepository.findByRoundIdAndTeamId(round.getId(), team.getId())).thenReturn(List.of());

        AdminTeamRoundDetailView detail = service.getTeamRoundDetail(competitionId, round.getId(), team.getId());

        assertThat(detail.questions()).isEmpty();
        assertThat(detail.teamName()).isEqualTo("Alpha");
        assertThat(detail.roundRank()).isEqualTo(1);
    }

    @Test
    void teamRoundDetailWhenClosedReturnsAllQuestionsWithOptionsStatusPointsAndSubmissionTime() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId, "MathVerse 2026", CompetitionStatus.COMPLETED, false);
        Round round = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Team teamA = team(UUID.randomUUID(), "Alpha");
        Team teamB = team(UUID.randomUUID(), "Bravo");
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));
        when(roundRepository.findById(round.getId())).thenReturn(Optional.of(round));
        RoundScore scoreA = score(round, teamA, 250, 2, 3);
        RoundScore scoreB = score(round, teamB, 100, 1, 1);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round.getId()))
                .thenReturn(List.of(scoreA, scoreB));

        Instant base = Instant.parse("2026-12-09T09:00:00Z");
        List<RoundQuestion> assignments = new ArrayList<>();
        List<Question> questions = new ArrayList<>();
        for (int index = 0; index < 9; index++) {
            Question question = org.mockito.Mockito.mock(Question.class);
            UUID questionId = UUID.randomUUID();
            when(question.getId()).thenReturn(questionId);
            when(question.getQuestionText()).thenReturn("Question " + (index + 1));
            when(question.getDifficulty()).thenReturn(index < 3 ? QuestionDifficulty.EASY
                    : index < 6 ? QuestionDifficulty.MEDIUM : QuestionDifficulty.HARD);
            when(question.getContentFormat()).thenReturn(ContentFormat.PLAIN_TEXT);
            when(question.getPoints()).thenReturn(index < 3 ? 100 : index < 6 ? 150 : 200);
            when(question.getMediaUrl()).thenReturn(null);
            when(question.getMediaAltText()).thenReturn(null);
            questions.add(question);

            RoundQuestion assignment = org.mockito.Mockito.mock(RoundQuestion.class);
            when(assignment.getQuestion()).thenReturn(question);
            when(assignment.getCreatedAt()).thenReturn(base.plusSeconds(index));
            assignments.add(assignment);

            QuestionOption optionA = option(OptionLabel.A, "A text", index % 2 == 0);
            QuestionOption optionB = option(OptionLabel.B, "B text", index % 2 == 1);
            when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(questionId))
                    .thenReturn(List.of(optionA, optionB));
        }
        when(roundQuestionRepository.findByRoundId(round.getId())).thenReturn(assignments);

        List<QuestionOption> firstQuestionOptions =
                questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(questions.get(0).getId());
        List<QuestionOption> secondQuestionOptions =
                questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(questions.get(1).getId());
        Submission correct = org.mockito.Mockito.mock(Submission.class);
        when(correct.getQuestion()).thenReturn(questions.get(0));
        when(correct.getSelectedOption()).thenReturn(firstQuestionOptions.get(0));
        when(correct.getIsCorrect()).thenReturn(true);
        when(correct.getPointsAwarded()).thenReturn(100);
        when(correct.getSubmittedAt()).thenReturn(base.plusSeconds(60));

        Submission incorrect = org.mockito.Mockito.mock(Submission.class);
        when(incorrect.getQuestion()).thenReturn(questions.get(1));
        when(incorrect.getSelectedOption()).thenReturn(secondQuestionOptions.get(0));
        when(incorrect.getIsCorrect()).thenReturn(false);
        when(incorrect.getPointsAwarded()).thenReturn(0);
        when(incorrect.getSubmittedAt()).thenReturn(base.plusSeconds(90));

        when(submissionRepository.findByRoundIdAndTeamId(round.getId(), teamA.getId()))
                .thenReturn(List.of(correct, incorrect));

        AdminTeamRoundDetailView detail = service.getTeamRoundDetail(competitionId, round.getId(), teamA.getId());

        assertThat(detail.teamId()).isEqualTo(teamA.getId());
        assertThat(detail.teamName()).isEqualTo("Alpha");
        assertThat(detail.roundPoints()).isEqualTo(250);
        assertThat(detail.correctAnswers()).isEqualTo(2);
        assertThat(detail.submittedAnswers()).isEqualTo(3);
        assertThat(detail.roundRank()).isEqualTo(1);
        assertThat(detail.questions()).hasSize(9);

        AdminTeamRoundDetailView.QuestionResult correctResult = detail.questions().get(0);
        assertThat(correctResult.questionText()).isEqualTo("Question 1");
        assertThat(correctResult.difficulty()).isEqualTo("EASY");
        assertThat(correctResult.points()).isEqualTo(100);
        assertThat(correctResult.status()).isEqualTo("CORRECT");
        assertThat(correctResult.pointsEarned()).isEqualTo(100);
        assertThat(correctResult.submittedAt()).isEqualTo(base.plusSeconds(60));
        assertThat(correctResult.selectedOption().optionLabel()).isEqualTo("A");
        assertThat(correctResult.selectedOption().optionText()).isEqualTo("A text");
        assertThat(correctResult.correctOption().optionLabel()).isEqualTo("A");

        AdminTeamRoundDetailView.QuestionResult incorrectResult = detail.questions().get(1);
        assertThat(incorrectResult.status()).isEqualTo("INCORRECT");
        assertThat(incorrectResult.pointsEarned()).isZero();
        assertThat(incorrectResult.selectedOption().optionLabel()).isEqualTo("A");
        assertThat(incorrectResult.correctOption().optionLabel()).isEqualTo("B");
        assertThat(incorrectResult.submittedAt()).isEqualTo(base.plusSeconds(90));

        AdminTeamRoundDetailView.QuestionResult unanswered = detail.questions().get(2);
        assertThat(unanswered.status()).isEqualTo("UNANSWERED");
        assertThat(unanswered.pointsEarned()).isZero();
        assertThat(unanswered.submittedAt()).isNull();
        assertThat(unanswered.selectedOption()).isNull();
        assertThat(unanswered.correctOption()).isNotNull();
        assertThat(detail.questions().get(8).difficulty()).isEqualTo("HARD");
        assertThat(detail.questions().get(8).points()).isEqualTo(200);
    }

    @Test
    void teamRoundDetailRejectsTeamThatDidNotParticipateInRound() {
        UUID competitionId = UUID.randomUUID();
        Competition competition = competition(competitionId, "MathVerse 2026", CompetitionStatus.ACTIVE, false);
        Round round = round(competition, 1, "Mind Maze", RoundStatus.RESULTS_PUBLISHED);
        Team teamA = team(UUID.randomUUID(), "Alpha");
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));
        when(roundRepository.findById(round.getId())).thenReturn(Optional.of(round));
        RoundScore scoreA = score(round, teamA, 100, 1, 1);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round.getId()))
                .thenReturn(List.of(scoreA));

        assertThatThrownBy(() -> service.getTeamRoundDetail(competitionId, round.getId(), UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoInteractions(roundQuestionRepository, questionOptionRepository, submissionRepository);
    }

    private static Competition competition(UUID id, String name, CompetitionStatus status, boolean paused) {
        Competition competition = org.mockito.Mockito.mock(Competition.class);
        when(competition.getId()).thenReturn(id);
        when(competition.getName()).thenReturn(name);
        when(competition.getStatus()).thenReturn(status);
        when(competition.getGlobalPaused()).thenReturn(paused);
        return competition;
    }

    private static Round round(Competition competition, int number, String name, RoundStatus status) {
        Round round = org.mockito.Mockito.mock(Round.class);
        when(round.getId()).thenReturn(UUID.randomUUID());
        when(round.getCompetition()).thenReturn(competition);
        when(round.getRoundNumber()).thenReturn((short) number);
        when(round.getRoundName()).thenReturn(name);
        when(round.getStatus()).thenReturn(status);
        when(round.getClosedAt()).thenReturn(AdminResultsServiceTestStatus.closedAt(status));
        when(round.getResultsVerifiedAt()).thenReturn(null);
        when(round.getResultsPublishedAt()).thenReturn(null);
        return round;
    }

    private static Team team(UUID id, String name) {
        Team team = org.mockito.Mockito.mock(Team.class);
        when(team.getId()).thenReturn(id);
        when(team.getTeamName()).thenReturn(name);
        return team;
    }

    private static RoundScore score(Round round, Team team, int points, int correct, int submitted) {
        RoundScore score = org.mockito.Mockito.mock(RoundScore.class);
        when(score.getRound()).thenReturn(round);
        when(score.getTeam()).thenReturn(team);
        when(score.getTotalPoints()).thenReturn(points);
        when(score.getCorrectAnswers()).thenReturn(correct);
        when(score.getSubmittedAnswers()).thenReturn(submitted);
        return score;
    }

    private static QuestionOption option(OptionLabel label, String text, boolean correct) {
        QuestionOption option = org.mockito.Mockito.mock(QuestionOption.class);
        when(option.getId()).thenReturn(UUID.randomUUID());
        when(option.getOptionLabel()).thenReturn(label);
        when(option.getOptionText()).thenReturn(text);
        when(option.getContentFormat()).thenReturn(ContentFormat.PLAIN_TEXT);
        when(option.getMediaUrl()).thenReturn(null);
        when(option.getMediaAltText()).thenReturn(null);
        when(option.getIsCorrect()).thenReturn(correct);
        return option;
    }

    private static final class AdminResultsServiceTestStatus {
        private static Instant closedAt(RoundStatus status) {
            return switch (status) {
                case ROUND_CLOSED, RESULTS_PENDING, RESULTS_VERIFIED, RESULTS_PUBLISHED ->
                        Instant.parse("2026-12-09T09:30:00Z");
                default -> null;
            };
        }
    }
}
