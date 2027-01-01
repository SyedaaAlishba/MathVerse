package com.mathverse.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ConflictException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionStatus;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.submission.Submission;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.submission.SubmissionResult;
import com.mathverse.superover.PauseCause;
import com.mathverse.superover.SuperOverCreationRequest;
import com.mathverse.superover.SuperOverService;
import com.mathverse.superover.SuperOverStandingView;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakParticipant;
import com.mathverse.superover.TieBreakParticipantRepository;
import com.mathverse.superover.TieBreakQuestion;
import com.mathverse.superover.TieBreakQuestionRepository;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.superover.TieBreakStatus;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;

/**
 * Unit tests for {@link SuperOverService} with Mockito.
 * Mockito strict mode: no lenient() on verifiable interactions, no skipped tests, no
 * weakened assertions.
 */
@ExtendWith(MockitoExtension.class)
class SuperOverServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-15T08:00:00Z");
    private static final UUID COMPETITION_ID = UUID.randomUUID();
    private static final int DURATION_SECONDS = 120;

    @Mock private TieBreakRepository tieBreakRepository;
    @Mock private TieBreakQuestionRepository tieBreakQuestionRepository;
    @Mock private TieBreakParticipantRepository tieBreakParticipantRepository;
    @Mock private QuestionRepository questionRepository;
    @Mock private QuestionOptionRepository questionOptionRepository;
    @Mock private SubmissionRepository submissionRepository;
    @Mock private RoundRepository roundRepository;
    @Mock private RoundParticipationRepository roundParticipationRepository;
    @Mock private RoundScoreRepository roundScoreRepository;
    @Mock private TeamRepository teamRepository;
    @Mock private CompetitionRepository competitionRepository;
    @Mock private AuditLogService auditLogService;

    private SuperOverService service;
    private AdminUser activeAdmin;
    private Competition competition;

    @BeforeEach
    void setUp() {
        service = new SuperOverService(
                tieBreakRepository, tieBreakQuestionRepository, tieBreakParticipantRepository,
                questionRepository, questionOptionRepository, submissionRepository, roundRepository,
                roundParticipationRepository, roundScoreRepository, teamRepository, competitionRepository,
                auditLogService, Clock.fixed(NOW, ZoneOffset.UTC));
        activeAdmin = mock(AdminUser.class);
        lenient().when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        lenient().when(activeAdmin.getId()).thenReturn(UUID.randomUUID());
        competition = mock(Competition.class);
        lenient().when(competition.getId()).thenReturn(COMPETITION_ID);
    }

    // =====================================================================
    // Creation
    // =====================================================================

    @Test
    void createSuperOver_requiresActiveAdmin() {
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        SuperOverCreationRequest request = request(UUID.randomUUID(), UUID.randomUUID());

        assertThatThrownBy(() -> service.createSuperOver(request, inactive))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> service.createSuperOver(request, null))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void createSuperOver_rejectsInvalidRequest() {
        UUID team = UUID.randomUUID();
        assertThatThrownBy(() -> service.createSuperOver(null, activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.createSuperOver(
                new SuperOverCreationRequest(null, List.of(UUID.randomUUID(), UUID.randomUUID()), DURATION_SECONDS),
                activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.createSuperOver(
                new SuperOverCreationRequest(COMPETITION_ID, List.of(UUID.randomUUID(), UUID.randomUUID()), 0),
                activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.createSuperOver(
                new SuperOverCreationRequest(COMPETITION_ID, List.of(team), DURATION_SECONDS),
                activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.createSuperOver(
                new SuperOverCreationRequest(COMPETITION_ID, List.of(team, team), DURATION_SECONDS),
                activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void createSuperOver_unknownCompetition_404() {
        when(competitionRepository.findById(COMPETITION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.createSuperOver(request(UUID.randomUUID(), UUID.randomUUID()), activeAdmin))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void createSuperOver_requiresRound4Verified() {
        givenCompetition();
        when(tieBreakRepository.findByCompetitionId(COMPETITION_ID)).thenReturn(List.of());
        Round r4 = mockRound(4, RoundStatus.RESULTS_PENDING, UUID.randomUUID());
        when(roundRepository.findByCompetitionIdAndRoundNumber(COMPETITION_ID, (short) 4)).thenReturn(Optional.of(r4));

        assertThatThrownBy(() -> service.createSuperOver(request(UUID.randomUUID(), UUID.randomUUID()), activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("verified");
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void createSuperOver_rejectsWhenRound4NotPresent() {
        givenCompetition();
        when(tieBreakRepository.findByCompetitionId(COMPETITION_ID)).thenReturn(List.of());
        when(roundRepository.findByCompetitionIdAndRoundNumber(COMPETITION_ID, (short) 4)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createSuperOver(request(UUID.randomUUID(), UUID.randomUUID()), activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void createSuperOver_rejectsDuplicateExecution() {
        givenCompetition();
        when(tieBreakRepository.findByCompetitionId(COMPETITION_ID)).thenReturn(List.of(mock(TieBreak.class)));

        assertThatThrownBy(() -> service.createSuperOver(request(UUID.randomUUID(), UUID.randomUUID()), activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("duplicate");
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void createSuperOver_requiresWinningPositionTie_lowerPositionTieRejected() {
        UUID round4Id = givenVerifiedRound4();
        UUID leader = UUID.randomUUID();
        UUID tiedLow1 = UUID.randomUUID();
        UUID tiedLow2 = UUID.randomUUID();

        List<RoundParticipation> participations = List.of(
                participation(activeTeam(leader)),
                participation(activeTeam(tiedLow1)),
                participation(activeTeam(tiedLow2)));
        List<RoundScore> scores = List.of(
                score(activeTeam(leader), 1000, 5),
                score(activeTeam(tiedLow1), 500, 4),
                score(activeTeam(tiedLow2), 500, 4));
        when(roundParticipationRepository.findByRoundIdAndEligibilityStatus(round4Id, EligibilityStatus.ELIGIBLE))
                .thenReturn(participations);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round4Id)).thenReturn(scores);

        assertThatThrownBy(() -> service.createSuperOver(request(leader, tiedLow1), activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("resolved the maximum-score tie");
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void createSuperOver_requiresExactlyFivePreparedQuestions() {
        WinningFixture fixture = givenWinningTie();
        when(questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER)).thenReturn(List.of());

        assertThatThrownBy(() -> service.createSuperOver(request(fixture.teamA(), fixture.teamB()), activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Prepare five Super Over questions");
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void createSuperOver_success_withOnePublishedQuestion() {
        WinningFixture fixture = givenWinningTie();
        Question published = question(UUID.randomUUID(), QuestionStatus.PUBLISHED, NOW);
        List<Question> bank = new ArrayList<>();
        bank.add(published);
        for (int i = 1; i <= 4; i++) {
            bank.add(question(UUID.randomUUID(), QuestionStatus.READY, NOW.plusSeconds(i)));
        }
        when(questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER)).thenReturn(bank);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(published.getId()))
                .thenReturn(List.of(
                        option(published, true), option(published, false),
                        option(published, false), option(published, false)));

        UUID tieBreakId = UUID.randomUUID();
        TieBreak saved = mock(TieBreak.class);
        lenient().when(saved.getId()).thenReturn(tieBreakId);
        when(tieBreakRepository.save(any(TieBreak.class))).thenReturn(saved);

        TieBreak result = service.createSuperOver(request(fixture.teamA(), fixture.teamB()), activeAdmin);

        assertThat(result).isSameAs(saved);
        verify(tieBreakParticipantRepository, times(2)).save(any(TieBreakParticipant.class));
        verify(tieBreakQuestionRepository, times(1)).save(any(TieBreakQuestion.class));
        verify(auditLogService).recordAdminEvent(
                activeAdmin, SuperOverService.AUDIT_SUPER_OVER_CREATED, SuperOverService.AUDIT_ENTITY_TYPE, tieBreakId,
                Map.of(
                        "competition_id", COMPETITION_ID.toString(),
                        "participants", 2,
                        "questions", 1,
                        "duration_seconds", DURATION_SECONDS,
                        "max_cumulative_points", 1000,
                        "round4_correct_answers", 5));
    }

    @Test
    void createSuperOver_allowsSameMasterQuestionReusedInDifferentCompetitions() {
        // Competition A: verified Round 4, teams A1/A2 tied at max.
        UUID teamA1 = UUID.randomUUID();
        UUID teamA2 = UUID.randomUUID();
        List<RoundParticipation> participationsA = List.of(participation(activeTeam(teamA1)), participation(activeTeam(teamA2)));
        List<RoundScore> scoresA = List.of(score(activeTeam(teamA1), 1000, 5), score(activeTeam(teamA2), 1000, 5));
        givenCompetition();
        when(tieBreakRepository.findByCompetitionId(COMPETITION_ID)).thenReturn(List.of());
        UUID round4IdA = UUID.randomUUID();
        Round r4A = mockRound(4, RoundStatus.RESULTS_VERIFIED, round4IdA);
        when(roundRepository.findByCompetitionIdAndRoundNumber(COMPETITION_ID, (short) 4))
                .thenReturn(Optional.of(r4A));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(COMPETITION_ID))
                .thenReturn(List.of(r4A));
        when(roundParticipationRepository.findByRoundIdAndEligibilityStatus(round4IdA, EligibilityStatus.ELIGIBLE))
                .thenReturn(participationsA);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round4IdA)).thenReturn(scoresA);

        // Competition B: verified Round 4, teams B1/B2 tied at max.
        Competition competitionB = mock(Competition.class);
        UUID competitionBId = UUID.randomUUID();
        lenient().when(competitionB.getId()).thenReturn(competitionBId);
        when(competitionRepository.findById(competitionBId)).thenReturn(Optional.of(competitionB));
        when(tieBreakRepository.findByCompetitionId(competitionBId)).thenReturn(List.of());
        UUID round4IdB = UUID.randomUUID();
        Round r4B = mockRound(4, RoundStatus.RESULTS_VERIFIED, round4IdB);
        lenient().when(r4B.getCompetition()).thenReturn(competitionB);
        UUID teamB1 = UUID.randomUUID();
        UUID teamB2 = UUID.randomUUID();
        List<RoundParticipation> participationsB = List.of(participation(activeTeam(teamB1)), participation(activeTeam(teamB2)));
        List<RoundScore> scoresB = List.of(score(activeTeam(teamB1), 1000, 5), score(activeTeam(teamB2), 1000, 5));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionBId, (short) 4))
                .thenReturn(Optional.of(r4B));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionBId))
                .thenReturn(List.of(r4B));
        when(roundParticipationRepository.findByRoundIdAndEligibilityStatus(round4IdB, EligibilityStatus.ELIGIBLE))
                .thenReturn(participationsB);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round4IdB)).thenReturn(scoresB);

        // Shared master Super Over question bank: five questions, exactly one published
        // (Q1). The same Q1 is reused by both competitions.
        Question q1 = question(UUID.randomUUID(), QuestionStatus.PUBLISHED, NOW);
        List<Question> bank = new ArrayList<>();
        bank.add(q1);
        for (int i = 1; i <= 4; i++) {
            bank.add(question(UUID.randomUUID(), QuestionStatus.READY, NOW.plusSeconds(i)));
        }
        when(questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER)).thenReturn(bank);
        when(questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(q1.getId()))
                .thenReturn(List.of(option(q1, true), option(q1, false), option(q1, false), option(q1, false)));

        // Simulate Q1 already assigned globally (e.g. used in another competition's
        // Super Over). The pre-fix global `existsByQuestionId` check would reject this;
        // the fix scopes uniqueness to the individual Super Over, so creation proceeds.
        lenient().when(tieBreakQuestionRepository.existsByQuestionId(q1.getId())).thenReturn(true);

        TieBreak savedA = mock(TieBreak.class);
        TieBreak savedB = mock(TieBreak.class);
        when(tieBreakRepository.save(any(TieBreak.class))).thenReturn(savedA).thenReturn(savedB);

        List<TieBreakQuestion> savedSlots = new ArrayList<>();
        when(tieBreakQuestionRepository.save(any(TieBreakQuestion.class)))
                .thenAnswer(invocation -> {
                    savedSlots.add(invocation.getArgument(0));
                    return invocation.getArgument(0);
                });

        TieBreak resultA = service.createSuperOver(request(teamA1, teamA2), activeAdmin);
        TieBreak resultB = service.createSuperOver(
                new SuperOverCreationRequest(competitionBId, List.of(teamB1, teamB2), DURATION_SECONDS), activeAdmin);

        assertThat(resultA).isSameAs(savedA);
        assertThat(resultB).isSameAs(savedB);
        // Both Super Overs reference the same master question Q1 (cross-competition reuse).
        assertThat(savedSlots).hasSize(2);
        assertThat(savedSlots).extracting(slot -> slot.getQuestion().getId()).containsOnly(q1.getId());
        assertThat(savedSlots.get(0).getTieBreak()).isSameAs(savedA);
        assertThat(savedSlots.get(1).getTieBreak()).isSameAs(savedB);
        assertThat(savedA).isNotSameAs(savedB);
    }

    // =====================================================================
    // Eligibility preview
    // =====================================================================

    @Test
    void getSuperOverEligibility_requiresActiveAdmin() {
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        assertThatThrownBy(() -> service.getSuperOverEligibility(COMPETITION_ID, inactive))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> service.getSuperOverEligibility(COMPETITION_ID, null))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void getSuperOverEligibility_requiresCompetitionId() {
        assertThatThrownBy(() -> service.getSuperOverEligibility(null, activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void getSuperOverEligibility_unknownCompetition_404() {
        when(competitionRepository.findById(COMPETITION_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getSuperOverEligibility(COMPETITION_ID, activeAdmin))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getSuperOverEligibility_requiresRound4VerifiedOrPublished() {
        givenCompetition();
        UUID round4Id = UUID.randomUUID();
        Round pendingRound4 = mockRound(4, RoundStatus.RESULTS_PENDING, round4Id);
        when(roundRepository.findByCompetitionIdAndRoundNumber(COMPETITION_ID, (short) 4))
                .thenReturn(Optional.of(pendingRound4));
        assertThatThrownBy(() -> service.getSuperOverEligibility(COMPETITION_ID, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("verified");
    }

    @Test
    void getSuperOverEligibility_acceptsRound4Published() {
        UUID round4Id = UUID.randomUUID();
        givenCompetition();
        Round publishedRound4 = mockRound(4, RoundStatus.RESULTS_PUBLISHED, round4Id);
        when(roundRepository.findByCompetitionIdAndRoundNumber(COMPETITION_ID, (short) 4))
                .thenReturn(Optional.of(publishedRound4));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(COMPETITION_ID))
                .thenReturn(List.of(publishedRound4));
        when(roundParticipationRepository.findByRoundIdAndEligibilityStatus(round4Id, EligibilityStatus.ELIGIBLE))
                .thenReturn(List.of());

        var view = service.getSuperOverEligibility(COMPETITION_ID, activeAdmin);
        assertThat(view.round4Status()).isEqualTo(RoundStatus.RESULTS_PUBLISHED);
    }

    @Test
    void getSuperOverEligibility_requiresRound4ToExist() {
        givenCompetition();
        when(roundRepository.findByCompetitionIdAndRoundNumber(COMPETITION_ID, (short) 4)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getSuperOverEligibility(COMPETITION_ID, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void getSuperOverEligibility_returnsTeamsStillTiedAtMaxAfterRound4CorrectAnswerComparison() {
        UUID round4Id = UUID.randomUUID();
        givenCompetition();
        Round r4 = mockRound(4, RoundStatus.RESULTS_VERIFIED, round4Id);
        when(roundRepository.findByCompetitionIdAndRoundNumber(COMPETITION_ID, (short) 4)).thenReturn(Optional.of(r4));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(COMPETITION_ID)).thenReturn(List.of(r4));
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        UUID teamC = UUID.randomUUID();
        UUID leader = UUID.randomUUID();
        List<RoundParticipation> participations = new ArrayList<>();
        participations.add(participation(activeTeam(teamA)));
        participations.add(participation(activeTeam(teamB)));
        participations.add(participation(activeTeam(teamC)));
        participations.add(participation(activeTeam(leader)));
        List<RoundScore> scores = List.of(
                score(activeTeam(teamA), 1000, 4),
                score(activeTeam(teamB), 1000, 4),
                score(activeTeam(teamC), 1000, 2),
                score(activeTeam(leader), 900, 9));
        when(roundParticipationRepository.findByRoundIdAndEligibilityStatus(round4Id, EligibilityStatus.ELIGIBLE))
                .thenReturn(participations);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round4Id)).thenReturn(scores);

        var view = service.getSuperOverEligibility(COMPETITION_ID, activeAdmin);

        assertThat(view.competitionId()).isEqualTo(COMPETITION_ID);
        assertThat(view.round4Status()).isEqualTo(RoundStatus.RESULTS_VERIFIED);
        assertThat(view.maxCumulativeScore()).isEqualTo(1000);
        assertThat(view.round4CorrectAnswers()).isEqualTo(4);
        assertThat(view.eligibleTeams()).hasSize(2);
        assertThat(view.eligibleTeams()).extracting("teamId").containsExactlyInAnyOrder(teamA, teamB);
        assertThat(view.eligibleTeams()).allSatisfy(team -> {
            assertThat(team.cumulativeScore()).isEqualTo(1000);
            assertThat(team.round4CorrectAnswers()).isEqualTo(4);
            assertThat(team.teamName()).isNotBlank();
        });
        // Nothing is enrolled; creation validation is untouched.
        verify(tieBreakRepository, never()).save(any());
        verify(tieBreakParticipantRepository, never()).save(any());
    }

    @Test
    void getSuperOverEligibility_singleRemainingTeamMeansRound4ComparisonResolvedTheTie() {
        UUID round4Id = givenVerifiedRound4();
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        List<RoundParticipation> participations = List.of(
                participation(activeTeam(teamA)),
                participation(activeTeam(teamB)));
        List<RoundScore> scores = List.of(
                score(activeTeam(teamA), 1000, 5),
                score(activeTeam(teamB), 1000, 4));
        when(roundParticipationRepository.findByRoundIdAndEligibilityStatus(round4Id, EligibilityStatus.ELIGIBLE))
                .thenReturn(participations);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round4Id)).thenReturn(scores);

        var view = service.getSuperOverEligibility(COMPETITION_ID, activeAdmin);

        assertThat(view.eligibleTeams()).hasSize(1);
        assertThat(view.eligibleTeams().get(0).teamId()).isEqualTo(teamA);
        // Creation would reject; no automatic Super Over.
        assertThatThrownBy(() -> service.createSuperOver(request(teamA, teamB), activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void getSuperOverEligibility_sumsCumulativeScoresAcrossRounds1To4() {
        givenCompetition();
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        UUID r1 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        UUID r3 = UUID.randomUUID();
        UUID r4 = UUID.randomUUID();
        List<Round> rounds = List.of(
                mockRound(1, RoundStatus.RESULTS_PUBLISHED, r1),
                mockRound(2, RoundStatus.RESULTS_PUBLISHED, r2),
                mockRound(3, RoundStatus.RESULTS_PUBLISHED, r3),
                mockRound(4, RoundStatus.RESULTS_VERIFIED, r4));
        when(roundRepository.findByCompetitionIdAndRoundNumber(COMPETITION_ID, (short) 4))
                .thenReturn(Optional.of(rounds.get(3)));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(COMPETITION_ID)).thenReturn(rounds);
        List<RoundParticipation> participations = List.of(
                participation(activeTeam(teamA)),
                participation(activeTeam(teamB)));
        when(roundParticipationRepository.findByRoundIdAndEligibilityStatus(r4, EligibilityStatus.ELIGIBLE))
                .thenReturn(participations);
        List<RoundScore> r1Scores = List.of(
                score(activeTeam(teamA), 500, 1), score(activeTeam(teamB), 500, 1));
        List<RoundScore> r2Scores = List.of(
                score(activeTeam(teamA), 500, 1), score(activeTeam(teamB), 500, 1));
        List<RoundScore> r3Scores = List.of(
                score(activeTeam(teamA), 500, 1), score(activeTeam(teamB), 500, 1));
        List<RoundScore> r4Scores = List.of(
                score(activeTeam(teamA), 350, 4), score(activeTeam(teamB), 350, 4));
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(r1)).thenReturn(r1Scores);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(r2)).thenReturn(r2Scores);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(r3)).thenReturn(r3Scores);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(r4)).thenReturn(r4Scores);

        var view = service.getSuperOverEligibility(COMPETITION_ID, activeAdmin);

        assertThat(view.maxCumulativeScore()).isEqualTo(1850);
        assertThat(view.eligibleTeams()).hasSize(2);
        assertThat(view.eligibleTeams()).allSatisfy(team -> assertThat(team.cumulativeScore()).isEqualTo(1850));
    }

    // =====================================================================
    // Resolution
    // =====================================================================

    @Test
    void resolveSuperOver_requiresActiveAdmin() {
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        assertThatThrownBy(() -> service.resolveSuperOver(UUID.randomUUID(), inactive, "note", UUID.randomUUID()))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> service.resolveSuperOver(UUID.randomUUID(), null, "note", UUID.randomUUID()))
                .isInstanceOf(ForbiddenOperationException.class);
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void resolveSuperOver_requiresMandatoryNote() {
        assertThatThrownBy(() -> service.resolveSuperOver(UUID.randomUUID(), activeAdmin, "", UUID.randomUUID()))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.resolveSuperOver(UUID.randomUUID(), activeAdmin, null, UUID.randomUUID()))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.resolveSuperOver(UUID.randomUUID(), activeAdmin, "   ", UUID.randomUUID()))
                .isInstanceOf(InvalidRequestException.class);
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void resolveSuperOver_requiresUnresolvedStatus() {
        UUID tieBreakId = UUID.randomUUID();
        UUID winnerTeamId = UUID.randomUUID();

        // Real entity: setter-driven state must be visible after resolution.
        TieBreak tb = newTieBreak(tieBreakId, TieBreakStatus.COMPLETED, null);

        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(tb));

        assertThatThrownBy(() -> service.resolveSuperOver(tieBreakId, activeAdmin, "note", winnerTeamId))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("UNRESOLVED");
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void resolveSuperOver_validResolution_withWinnerParticipant() {
        UUID tieBreakId = UUID.randomUUID();
        UUID winnerTeamId = UUID.randomUUID();

        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(COMPETITION_ID);

        TieBreak tb = newTieBreak(tieBreakId, TieBreakStatus.UNRESOLVED, competition);

        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(tb));
        when(tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreakId, winnerTeamId)).thenReturn(true);

        Team winnerTeam = mock(Team.class);
        when(teamRepository.findById(winnerTeamId)).thenReturn(Optional.of(winnerTeam));

        when(tieBreakRepository.save(any(TieBreak.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TieBreak resolved = service.resolveSuperOver(tieBreakId, activeAdmin, "Admin resolved tie", winnerTeamId);

        assertThat(resolved.getStatus()).isEqualTo(TieBreakStatus.COMPLETED);
        assertThat(resolved.getWinnerTeam()).isSameAs(winnerTeam);
        assertThat(resolved.getResolutionNote()).isEqualTo("Admin resolved tie");
        assertThat(resolved.getClosedAt()).isNotNull();
        assertThat(resolved.getUpdatedAt()).isNotNull();
        verify(auditLogService).recordAdminEvent(
                activeAdmin, "SUPER_OVER_RESOLVED", "TIE_BREAK", tieBreakId,
                Map.of("competition_id", COMPETITION_ID.toString(),
                        "resolution_note", "Admin resolved tie",
                        "winner_team_id", winnerTeamId.toString(),
                        "resolved_at", "2027-01-15T08:00:00Z")
        );
        verify(tieBreakRepository).save(tb);
    }

    @Test
    void resolveSuperOver_invalidWinner_notParticipant() {
        UUID tieBreakId = UUID.randomUUID();
        UUID nonParticipantId = UUID.randomUUID();

        TieBreak tb = mock(TieBreak.class);
        when(tb.getId()).thenReturn(tieBreakId);
        when(tb.getStatus()).thenReturn(TieBreakStatus.UNRESOLVED);
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(tb));

        assertThatThrownBy(() -> service.resolveSuperOver(tieBreakId, activeAdmin, "note", nonParticipantId))
                .isInstanceOf(ForbiddenOperationException.class)
                .hasMessageContaining("not a registered Super Over participant");
    }

    @Test
    void resolveSuperOver_auditRecorded_withResolutionNote() {
        UUID tieBreakId = UUID.randomUUID();
        UUID winnerTeamId = UUID.randomUUID();

        TieBreak tb = newTieBreak(tieBreakId, TieBreakStatus.UNRESOLVED, competition);

        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(tb));
        when(tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreakId, winnerTeamId)).thenReturn(true);

        Team winnerTeam = mock(Team.class);
        when(teamRepository.findById(winnerTeamId)).thenReturn(Optional.of(winnerTeam));

        when(tieBreakRepository.save(any(TieBreak.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.resolveSuperOver(tieBreakId, activeAdmin, "Admin resolved tie", winnerTeamId);

        verify(auditLogService).recordAdminEvent(
                activeAdmin, "SUPER_OVER_RESOLVED", "TIE_BREAK", tieBreakId,
                Map.of("competition_id", COMPETITION_ID.toString(),
                        "resolution_note", "Admin resolved tie",
                        "winner_team_id", winnerTeamId.toString(),
                        "resolved_at", "2027-01-15T08:00:00Z")
        );
    }

    @Test
    void resolveSuperOver_duplicateResolution_rejected() {
        UUID tieBreakId = UUID.randomUUID();

        TieBreak tb = newTieBreak(tieBreakId, TieBreakStatus.COMPLETED, null);

        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(tb));

        assertThatThrownBy(() -> service.resolveSuperOver(tieBreakId, activeAdmin, "note", UUID.randomUUID()))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("UNRESOLVED");
        verify(tieBreakRepository, never()).save(any());
    }

    // =====================================================================
    // Independent Super Over pause / resume
    // =====================================================================

    @Test
    void pauseSuperOver_resumeSuperOver_preservesOneSharedTimer_withoutTouchingCompetitionPause() {
        MutableClock clock = new MutableClock(NOW);
        SuperOverService pauseResumeService = newSuperOverService(clock);
        UUID tieBreakId = UUID.randomUUID();
        TieBreak tieBreak = newTieBreak(tieBreakId, TieBreakStatus.ACTIVE, competition);
        tieBreak.setStartedAt(NOW);
        tieBreak.setDeadlineAt(NOW.plusSeconds(120));
        Instant originalDeadline = tieBreak.getDeadlineAt();
        when(competition.getId()).thenReturn(COMPETITION_ID);
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(tieBreak));
        when(tieBreakRepository.save(any(TieBreak.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(tieBreakQuestionRepository.save(any(TieBreakQuestion.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TieBreakQuestion first = slot(tieBreak, 1, originalDeadline);
        TieBreakQuestion second = slot(tieBreak, 2, originalDeadline);
        when(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreakId))
                .thenReturn(List.of(first, second));

        clock.advanceSeconds(30);
        TieBreak paused = pauseResumeService.pauseSuperOver(tieBreakId, activeAdmin);

        assertThat(paused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(paused.getPausedAt()).isEqualTo(NOW.plusSeconds(30));
        assertThat(paused.getRemainingSecondsAtPause()).isEqualTo(90);
        assertThat(paused.getDeadlineAt()).isEqualTo(originalDeadline); // frozen; restored on resume
        assertThat(first.getDeadlineAt()).isEqualTo(originalDeadline);
        assertThat(second.getDeadlineAt()).isEqualTo(originalDeadline);
        verify(competition, never()).setGlobalPaused(anyBoolean());
        verify(auditLogService).recordAdminEvent(
                activeAdmin, SuperOverService.AUDIT_SUPER_OVER_PAUSED,
                SuperOverService.AUDIT_ENTITY_TYPE, tieBreakId,
                Map.of("competition_id", COMPETITION_ID.toString(),
                        "paused_at", NOW.plusSeconds(30).toString(),
                        "remaining_seconds", 90));

        clock.advanceSeconds(15); // time spent paused does not consume Super Over time
        TieBreak resumed = pauseResumeService.resumeSuperOver(tieBreakId, activeAdmin);
        Instant resumedAt = NOW.plusSeconds(45);
        Instant restoredDeadline = resumedAt.plusSeconds(90);

        assertThat(resumed.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(resumed.getPausedAt()).isNull();
        assertThat(resumed.getRemainingSecondsAtPause()).isNull();
        assertThat(resumed.getDeadlineAt()).isEqualTo(restoredDeadline);
        assertThat(restoredDeadline).isEqualTo(originalDeadline.plusSeconds(15));
        assertThat(first.getDeadlineAt()).isEqualTo(restoredDeadline);
        assertThat(second.getDeadlineAt()).isEqualTo(restoredDeadline);
        assertThat(restoredDeadline).isEqualTo(first.getDeadlineAt()).isEqualTo(second.getDeadlineAt());
        verify(competition, never()).setGlobalPaused(anyBoolean());
        verify(auditLogService).recordAdminEvent(
                activeAdmin, SuperOverService.AUDIT_SUPER_OVER_RESUMED,
                SuperOverService.AUDIT_ENTITY_TYPE, tieBreakId,
                Map.of("competition_id", COMPETITION_ID.toString(),
                        "resumed_at", resumedAt.toString(),
                        "remaining_seconds", 90,
                        "new_deadline_at", restoredDeadline.toString()));
    }

    @Test
    void pauseSuperOver_requiresActiveAdminAndActiveSuperOver() {
        UUID tieBreakId = UUID.randomUUID();
        assertThatThrownBy(() -> service.pauseSuperOver(tieBreakId, null))
                .isInstanceOf(ForbiddenOperationException.class);
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        assertThatThrownBy(() -> service.pauseSuperOver(tieBreakId, inactive))
                .isInstanceOf(ForbiddenOperationException.class);

        TieBreak ready = newTieBreak(tieBreakId, TieBreakStatus.READY, competition);
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(ready));
        assertThatThrownBy(() -> service.pauseSuperOver(tieBreakId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class);
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void resumeSuperOver_requiresPausedStatus() {
        UUID tieBreakId = UUID.randomUUID();
        TieBreak active = newTieBreak(tieBreakId, TieBreakStatus.ACTIVE, competition);
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(active));

        assertThatThrownBy(() -> service.resumeSuperOver(tieBreakId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class);
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void resumeSuperOver_rejectsLegacyNullPauseCauseWithoutChangingState() {
        UUID tieBreakId = UUID.randomUUID();
        TieBreak legacyPaused = newTieBreak(tieBreakId, TieBreakStatus.PAUSED, competition);
        legacyPaused.setPauseCause(null);
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(legacyPaused));

        assertThatThrownBy(() -> service.resumeSuperOver(tieBreakId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("pause cause is unresolved");

        assertThat(legacyPaused.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(legacyPaused.getPauseCause()).isNull();
        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void recoverLegacyPauseCause_requiresActiveAdminAndIndependentOrGlobalSelection() {
        UUID tieBreakId = UUID.randomUUID();
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);

        assertThatThrownBy(() -> service.recoverLegacyPauseCause(tieBreakId, null, PauseCause.INDEPENDENT))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> service.recoverLegacyPauseCause(tieBreakId, inactive, PauseCause.GLOBAL))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> service.recoverLegacyPauseCause(tieBreakId, activeAdmin, null))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.recoverLegacyPauseCause(tieBreakId, activeAdmin, PauseCause.NONE))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("INDEPENDENT or GLOBAL");

        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void recoverLegacyPauseCause_rejectsNonPausedAndAlreadyClassifiedRecords() {
        UUID activeId = UUID.randomUUID();
        TieBreak active = newTieBreak(activeId, TieBreakStatus.ACTIVE, competition);
        when(tieBreakRepository.findByIdForUpdate(activeId)).thenReturn(Optional.of(active));

        assertThatThrownBy(() -> service.recoverLegacyPauseCause(activeId, activeAdmin, PauseCause.INDEPENDENT))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("PAUSED");

        UUID classifiedId = UUID.randomUUID();
        TieBreak classified = newTieBreak(classifiedId, TieBreakStatus.PAUSED, competition);
        classified.setPauseCause(PauseCause.INDEPENDENT);
        when(tieBreakRepository.findByIdForUpdate(classifiedId)).thenReturn(Optional.of(classified));

        assertThatThrownBy(() -> service.recoverLegacyPauseCause(classifiedId, activeAdmin, PauseCause.GLOBAL))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("already has a recorded pause cause");

        verify(tieBreakRepository, never()).save(any());
    }

    @Test
    void recoverLegacyPauseCause_independentPersistsAuditsAndThenAllowsNormalResume() {
        UUID tieBreakId = UUID.randomUUID();
        TieBreak legacyPaused = newTieBreak(tieBreakId, TieBreakStatus.PAUSED, competition);
        legacyPaused.setPauseCause(null);
        legacyPaused.setPausedAt(NOW.minusSeconds(5));
        legacyPaused.setRemainingSecondsAtPause(90);
        legacyPaused.setDeadlineAt(NOW.plusSeconds(60));
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(legacyPaused));
        when(tieBreakRepository.save(any(TieBreak.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TieBreak recovered = service.recoverLegacyPauseCause(tieBreakId, activeAdmin, PauseCause.INDEPENDENT);

        assertThat(recovered.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(recovered.getPauseCause()).isEqualTo(PauseCause.INDEPENDENT);
        assertThat(recovered.getUpdatedAt()).isEqualTo(NOW);
        verify(auditLogService).recordAdminEvent(
                activeAdmin, SuperOverService.AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED,
                SuperOverService.AUDIT_ENTITY_TYPE, tieBreakId,
                Map.of("competition_id", COMPETITION_ID.toString(),
                        "previous_pause_cause", "NULL",
                        "selected_pause_cause", PauseCause.INDEPENDENT.name(),
                        "recovered_at", NOW.toString()));
        verify(competition, never()).setGlobalPaused(anyBoolean());

        TieBreak resumed = service.resumeSuperOver(tieBreakId, activeAdmin);

        assertThat(resumed.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(resumed.getPauseCause()).isEqualTo(PauseCause.NONE);
        assertThat(resumed.getPauseCause()).isNotEqualTo(PauseCause.INDEPENDENT);
    }

    @Test
    void recoverLegacyPauseCause_globalWhileCompetitionStillGloballyPausedKeepsSuperOverPaused() {
        UUID tieBreakId = UUID.randomUUID();
        TieBreak legacyPaused = newTieBreak(tieBreakId, TieBreakStatus.PAUSED, competition);
        legacyPaused.setPauseCause(null);
        legacyPaused.setPausedAt(NOW.minusSeconds(10));
        legacyPaused.setRemainingSecondsAtPause(80);
        legacyPaused.setDeadlineAt(NOW.plusSeconds(80));
        when(competition.getGlobalPaused()).thenReturn(true);
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(legacyPaused));
        when(tieBreakRepository.save(any(TieBreak.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TieBreak recovered = service.recoverLegacyPauseCause(tieBreakId, activeAdmin, PauseCause.GLOBAL);

        assertThat(recovered.getStatus()).isEqualTo(TieBreakStatus.PAUSED);
        assertThat(recovered.getPauseCause()).isEqualTo(PauseCause.GLOBAL);
        assertThat(recovered.getPausedAt()).isEqualTo(NOW.minusSeconds(10));
        assertThat(recovered.getRemainingSecondsAtPause()).isEqualTo(80);
        verify(auditLogService).recordAdminEvent(
                activeAdmin, SuperOverService.AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED,
                SuperOverService.AUDIT_ENTITY_TYPE, tieBreakId,
                Map.of("competition_id", COMPETITION_ID.toString(),
                        "previous_pause_cause", "NULL",
                        "selected_pause_cause", PauseCause.GLOBAL.name(),
                        "recovered_at", NOW.toString()));
        verify(auditLogService, never()).recordAdminEvent(
                any(), org.mockito.ArgumentMatchers.eq(SuperOverService.AUDIT_SUPER_OVER_RESUMED),
                any(), any(), any());

        assertThatThrownBy(() -> service.resumeSuperOver(tieBreakId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("globally paused");

        when(tieBreakRepository.findByCompetitionIdAndPauseCause(COMPETITION_ID, PauseCause.GLOBAL))
                .thenReturn(Optional.of(legacyPaused));
        service.resumeForGlobalCompetition(COMPETITION_ID, NOW.plusSeconds(5));

        assertThat(legacyPaused.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(legacyPaused.getPauseCause()).isEqualTo(PauseCause.NONE);
    }

    @Test
    void recoverLegacyPauseCause_globalWhenCompetitionAlreadyResumedResumesWithPreservedTimerAndAudit() {
        UUID tieBreakId = UUID.randomUUID();
        Instant originalDeadline = NOW.plusSeconds(90).plusMillis(500);
        TieBreak legacyPaused = newTieBreak(tieBreakId, TieBreakStatus.PAUSED, competition);
        legacyPaused.setPauseCause(null);
        legacyPaused.setPausedAt(NOW.minusSeconds(10).plusMillis(-250));
        legacyPaused.setRemainingSecondsAtPause(100); // integer snapshot of the 100.75s actually left
        legacyPaused.setDeadlineAt(originalDeadline);
        when(competition.getGlobalPaused()).thenReturn(false);
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(legacyPaused));
        when(tieBreakRepository.save(any(TieBreak.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(tieBreakQuestionRepository.save(any(TieBreakQuestion.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TieBreakQuestion first = slot(legacyPaused, 1, originalDeadline);
        TieBreakQuestion second = slot(legacyPaused, 2, originalDeadline);
        when(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreakId))
                .thenReturn(List.of(first, second));

        TieBreak recovered = service.recoverLegacyPauseCause(tieBreakId, activeAdmin, PauseCause.GLOBAL);

        // 10.25 paused seconds are shifted onto the original deadline; the integer API
        // snapshot is not allowed to truncate the preserved sub-second remainder.
        Instant restoredDeadline = originalDeadline.plusSeconds(10).plusMillis(250);
        assertThat(recovered.getStatus()).isEqualTo(TieBreakStatus.ACTIVE);
        assertThat(recovered.getPauseCause()).isEqualTo(PauseCause.NONE);
        assertThat(recovered.getPausedAt()).isNull();
        assertThat(recovered.getRemainingSecondsAtPause()).isNull();
        assertThat(recovered.getDeadlineAt()).isEqualTo(restoredDeadline);
        assertThat(restoredDeadline).isEqualTo(NOW.plusSeconds(100).plusMillis(750));
        assertThat(first.getDeadlineAt()).isEqualTo(restoredDeadline);
        assertThat(second.getDeadlineAt()).isEqualTo(restoredDeadline);

        verify(auditLogService).recordAdminEvent(
                activeAdmin, SuperOverService.AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED,
                SuperOverService.AUDIT_ENTITY_TYPE, tieBreakId,
                Map.of("competition_id", COMPETITION_ID.toString(),
                        "previous_pause_cause", "NULL",
                        "selected_pause_cause", PauseCause.GLOBAL.name(),
                        "recovered_at", NOW.toString()));
        verify(auditLogService).recordAdminEvent(
                activeAdmin, SuperOverService.AUDIT_SUPER_OVER_RESUMED,
                SuperOverService.AUDIT_ENTITY_TYPE, tieBreakId,
                Map.of("competition_id", COMPETITION_ID.toString(),
                        "resumed_at", NOW.toString(),
                        "remaining_seconds", 100,
                        "new_deadline_at", restoredDeadline.toString()));
        verify(competition, never()).setGlobalPaused(anyBoolean());
    }

    // =====================================================================
    // Submission
    // =====================================================================

    @Test
    void acceptSuperOverAnswer_sameOptionRetry_returnsExistingAcceptedSubmission() {
        UUID teamId = UUID.randomUUID();
        UUID tieBreakQuestionId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID acceptedOptionId = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        Instant acceptedAt = NOW.minusSeconds(5);
        stubExistingAcceptedSubmission(teamId, tieBreakQuestionId, questionId, acceptedOptionId, submissionId, acceptedAt);

        SubmissionResult result = service.acceptSuperOverAnswer(teamId, tieBreakQuestionId, acceptedOptionId);

        assertThat(result.alreadyAccepted()).isTrue();
        assertThat(result.submissionId()).isEqualTo(submissionId);
        assertThat(result.questionId()).isEqualTo(questionId);
        assertThat(result.acceptedAt()).isEqualTo(acceptedAt);
        verify(submissionRepository, never()).save(any());
    }

    @Test
    void acceptSuperOverAnswer_differentOptionRetry_returnsConflict() {
        UUID teamId = UUID.randomUUID();
        UUID tieBreakQuestionId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID acceptedOptionId = UUID.randomUUID();
        UUID retryOptionId = UUID.randomUUID();
        stubExistingAcceptedSubmission(
                teamId, tieBreakQuestionId, questionId, acceptedOptionId, UUID.randomUUID(), NOW.minusSeconds(5));

        assertThatThrownBy(() -> service.acceptSuperOverAnswer(teamId, tieBreakQuestionId, retryOptionId))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.getMessage()).isEqualTo("A different answer has already been accepted for this question");
                    assertThat(ex.status().value()).isEqualTo(409);
                });
        verify(submissionRepository, never()).save(any());
    }

    @Test
    void acceptSuperOverAnswer_rejectsWhenSuperOverPaused() {
        UUID tieBreakQuestionId = UUID.randomUUID();
        UUID tieBreakId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID optionId = UUID.randomUUID();

        TieBreak tieBreak = mock(TieBreak.class);
        when(tieBreak.getId()).thenReturn(tieBreakId);
        when(tieBreak.getStatus()).thenReturn(TieBreakStatus.PAUSED);

        Question question = question(questionId, QuestionStatus.PUBLISHED, NOW);
        TieBreakQuestion slot = mock(TieBreakQuestion.class);
        when(slot.getTieBreak()).thenReturn(tieBreak);
        when(slot.getQuestion()).thenReturn(question);

        when(tieBreakQuestionRepository.findById(tieBreakQuestionId)).thenReturn(Optional.of(slot));
        when(tieBreakQuestionRepository.findByIdForUpdate(tieBreakQuestionId)).thenReturn(Optional.of(slot));
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(tieBreak));
        Team activeTeam = mock(Team.class);
        when(activeTeam.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(activeTeam));
        when(tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreakId, teamId)).thenReturn(true);

        assertThatThrownBy(() -> service.acceptSuperOverAnswer(teamId, tieBreakQuestionId, optionId))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("not active");
        verify(submissionRepository, never()).save(any());
    }

    @Test
    void acceptSuperOverAnswer_rejectsWhenCompetitionPaused() {
        UUID tieBreakQuestionId = UUID.randomUUID();
        UUID tieBreakId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID optionId = UUID.randomUUID();

        TieBreak tieBreak = mock(TieBreak.class);
        when(tieBreak.getId()).thenReturn(tieBreakId);

        Question question = question(questionId, QuestionStatus.PUBLISHED, NOW);

        TieBreakQuestion slot = mock(TieBreakQuestion.class);
        when(slot.getTieBreak()).thenReturn(tieBreak);
        when(slot.getQuestion()).thenReturn(question);

        Competition pausedCompetition = mock(Competition.class);
        when(pausedCompetition.getGlobalPaused()).thenReturn(true);
        when(tieBreak.getCompetition()).thenReturn(pausedCompetition);

        when(tieBreakQuestionRepository.findById(tieBreakQuestionId)).thenReturn(Optional.of(slot));
        when(tieBreakQuestionRepository.findByIdForUpdate(tieBreakQuestionId)).thenReturn(Optional.of(slot));
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(tieBreak));
        Team activeTeam = mock(Team.class);
        when(activeTeam.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(activeTeam));
        when(tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreakId, teamId)).thenReturn(true);

        assertThatThrownBy(() -> service.acceptSuperOverAnswer(teamId, tieBreakQuestionId, optionId))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("global pause");
        verify(submissionRepository, never()).save(any());
    }

    // =====================================================================
    // Standings and dynamic placements
    // =====================================================================

    private record SubEvent(Instant submittedAt, boolean isCorrect, Integer pointsAwarded) {
    }

    private record TeamStanding(UUID teamId, String teamName, List<SubEvent> submissions) {
    }

    @Test
    void standings_twoTeams_preservesExistingWinnerOnlyDisplay() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(1), false, 0)))
                ));

        assertThat(standings).hasSize(2);
        assertThat(standings.get(0).teamId()).isEqualTo(alpha);
        assertThat(standings.get(0).placement()).isEqualTo(1);
        assertThat(standings.get(1).teamId()).isEqualTo(beta);
        assertThat(standings.get(1).placement()).isEqualTo(2);
        assertThat(standings).noneMatch(s -> s.placement() == 3);
    }

    @Test
    void standings_threeTeams_uniquePlacements() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100), subEvent(NOW.plusSeconds(1), true, 100), subEvent(NOW.plusSeconds(2), true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(3), true, 100), subEvent(NOW.plusSeconds(4), true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(5), true, 100)))
                ));

        assertThat(standings).hasSize(3);
        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactly(alpha, beta, gamma);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3);
    }

    @Test
    void standings_fourTeams_uniquePlacements() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        UUID delta = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100), subEvent(NOW.plusSeconds(1), true, 100), subEvent(NOW.plusSeconds(2), true, 100), subEvent(NOW.plusSeconds(3), true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(4), true, 100), subEvent(NOW.plusSeconds(5), true, 100), subEvent(NOW.plusSeconds(6), true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(7), true, 100), subEvent(NOW.plusSeconds(8), true, 100))),
                        teamStanding(delta, "Delta", List.of(subEvent(NOW.plusSeconds(9), true, 100)))
                ));

        assertThat(standings).hasSize(4);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3, 4);
    }

    @Test
    void standings_fiveTeams_uniquePlacements() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        UUID delta = UUID.randomUUID();
        UUID epsilon = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100), subEvent(NOW.plusSeconds(1), true, 100), subEvent(NOW.plusSeconds(2), true, 100), subEvent(NOW.plusSeconds(3), true, 100), subEvent(NOW.plusSeconds(4), true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(5), true, 100), subEvent(NOW.plusSeconds(6), true, 100), subEvent(NOW.plusSeconds(7), true, 100), subEvent(NOW.plusSeconds(8), true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(9), true, 100), subEvent(NOW.plusSeconds(10), true, 100), subEvent(NOW.plusSeconds(11), true, 100))),
                        teamStanding(delta, "Delta", List.of(subEvent(NOW.plusSeconds(12), true, 100), subEvent(NOW.plusSeconds(13), true, 100))),
                        teamStanding(epsilon, "Epsilon", List.of(subEvent(NOW.plusSeconds(14), true, 100)))
                ));

        assertThat(standings).hasSize(5);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void standings_tieForSecond_sharesPositionConsecutiveNoSkip() {
        // Alpha wins; Beta and Gamma tie exactly, so both are 2nd and Delta is 3rd (not 4th).
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        UUID delta = UUID.randomUUID();
        Instant tiedAt = NOW.plusSeconds(10);

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100), subEvent(NOW.plusSeconds(1), true, 100), subEvent(NOW.plusSeconds(2), true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(tiedAt, true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(tiedAt, true, 100))),
                        teamStanding(delta, "Delta", List.of(subEvent(NOW.plusSeconds(20), true, 100)))
                ));

        assertThat(standings).hasSize(4);
        assertThat(standings.get(0).teamId()).isEqualTo(alpha);
        assertThat(standings.get(0).placement()).isEqualTo(1);
        assertThat(standings.get(3).teamId()).isEqualTo(delta);
        assertThat(standings.get(3).placement()).isEqualTo(3);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 2, 3);
        assertThat(standings).filteredOn(s -> s.placement() == 2)
                .extracting(SuperOverStandingView::teamId)
                .containsExactlyInAnyOrder(beta, gamma);
    }

    @Test
    void standings_tieForThird_sharesPosition() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        UUID delta = UUID.randomUUID();
        Instant tiedAt = NOW.plusSeconds(10);

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100), subEvent(NOW.plusSeconds(1), true, 100), subEvent(NOW.plusSeconds(2), true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(3), true, 100), subEvent(NOW.plusSeconds(4), true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(tiedAt, true, 100))),
                        teamStanding(delta, "Delta", List.of(subEvent(tiedAt, true, 100)))
                ));

        assertThat(standings).hasSize(4);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3, 3);
    }

    @Test
    void standings_consecutiveRankingAfterTies_oneTwoTwoThreeFour() {
        // Alpha wins; Beta and Gamma tie for 2nd; Delta 3rd; Epsilon 4th.
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        UUID delta = UUID.randomUUID();
        UUID epsilon = UUID.randomUUID();
        Instant tiedAt = NOW.plusSeconds(10);

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100), subEvent(NOW.plusSeconds(1), true, 100), subEvent(NOW.plusSeconds(2), true, 100), subEvent(NOW.plusSeconds(3), true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(tiedAt, true, 100), subEvent(tiedAt.plusSeconds(1), true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(tiedAt, true, 100), subEvent(tiedAt.plusSeconds(1), true, 100))),
                        teamStanding(delta, "Delta", List.of(subEvent(NOW.plusSeconds(20), true, 100))),
                        teamStanding(epsilon, "Epsilon", List.of(subEvent(NOW.plusSeconds(30), false, 0)))
                ));

        assertThat(standings).hasSize(5);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 2, 3, 4);
    }

    @Test
    void standings_equalScoreDifferentCorrectAnswers_usesCorrectAnswerTiebreak() {
        // Same score (100), Beta has more correct answers (2 vs 1) so Beta ranks ahead.
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        // Score 100 from two 50-point correct answers.
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(1), true, 50), subEvent(NOW.plusSeconds(2), true, 50))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(3), true, 100)))
                ));

        assertThat(standings).hasSize(3);
        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactly(alpha, beta, gamma);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3);
    }

    @Test
    void standings_equalScoreAndCorrectAnswers_usesEarliestTimestampTiebreak() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        Instant earlier = NOW.plusSeconds(1);
        Instant later = NOW.plusSeconds(5);

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(later, true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(earlier, true, 100)))
                ));

        assertThat(standings).hasSize(3);
        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactly(alpha, gamma, beta);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3);
    }

    @Test
    void standings_exactPerformanceTie_sharesPosition() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        Instant tiedAt = NOW.plusSeconds(10);

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(tiedAt, true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(tiedAt, true, 100)))
                ));

        assertThat(standings).hasSize(3);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 2);
    }

    @Test
    void standings_teamsWithZeroCorrectAnswers() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(1), false, 0))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(2), false, 0)))
                ));

        assertThat(standings).hasSize(3);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 2);
    }

    @Test
    void standings_equalScoreAndCorrectAnswers_nullSubmittedAtRanksAfterNonNullTimestamp() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();

        // Beta and Gamma have the same score/correct-answer data shape, but Beta's only
        // correct submission has a null submittedAt. Null timestamps are not eligible
        // ranking evidence, so Beta's submission is excluded entirely and Gamma ranks ahead.
        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(null, true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(5), true, 100)))
                ));

        assertThat(standings).extracting(SuperOverStandingView::teamId)
                .containsExactly(alpha, gamma, beta);
        assertThat(standings).extracting(SuperOverStandingView::placement)
                .containsExactly(1, 2, 3);
        // Null-timestamp submission is excluded from standings evidence.
        SuperOverStandingView betaStanding = standings.stream()
                .filter(s -> s.teamId().equals(beta))
                .findFirst()
                .orElseThrow();
        assertThat(betaStanding.score()).isEqualTo(0);
        assertThat(betaStanding.placement()).isEqualTo(3);

        SuperOverStandingView gammaStanding = standings.stream()
                .filter(s -> s.teamId().equals(gamma))
                .findFirst()
                .orElseThrow();
        assertThat(gammaStanding.score()).isEqualTo(100);
        assertThat(gammaStanding.placement()).isEqualTo(2);
    }

    @Test
    void standings_equalScoreAndCorrectAnswers_bothNullSubmittedAt_sharePlacement() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();

        // Beta and Gamma both have only null-submittedAt correct submissions. Those
        // submissions are excluded from standings evidence, so both teams tie at zero
        // and share placement (UUID ordering may stabilize display order only).
        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(null, true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(null, true, 100)))
                ));

        SuperOverStandingView betaStanding = standings.stream()
                .filter(s -> s.teamId().equals(beta))
                .findFirst()
                .orElseThrow();
        SuperOverStandingView gammaStanding = standings.stream()
                .filter(s -> s.teamId().equals(gamma))
                .findFirst()
                .orElseThrow();

        assertThat(betaStanding.score()).isEqualTo(0);
        assertThat(gammaStanding.score()).isEqualTo(0);
        assertThat(betaStanding.placement()).isEqualTo(2);
        assertThat(gammaStanding.placement()).isEqualTo(2);
        assertThat(standings.subList(1, 3)).extracting(SuperOverStandingView::placement)
                .containsExactly(2, 2);
        // Display order is deterministic (UUID tie-breaker), but placement is shared.
        assertThat(standings.subList(1, 3)).extracting(SuperOverStandingView::teamId)
                .containsExactlyElementsOf(
                        java.util.stream.Stream.of(beta, gamma).sorted().toList());
    }

    @Test
    void standings_manualWinnerResolution_winnerAlwaysFirst() {
        // Manually resolved winner Alpha has the lowest score but remains 1st place.
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, false, 0))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(1), true, 100), subEvent(NOW.plusSeconds(2), true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(3), true, 100)))
                ));

        assertThat(standings).hasSize(3);
        assertThat(standings.get(0).teamId()).isEqualTo(alpha);
        assertThat(standings.get(0).placement()).isEqualTo(1);
        assertThat(standings.get(1).teamId()).isEqualTo(beta);
        assertThat(standings.get(1).placement()).isEqualTo(2);
        assertThat(standings.get(2).teamId()).isEqualTo(gamma);
        assertThat(standings.get(2).placement()).isEqualTo(3);
    }

    @Test
    void standings_unresolvedSuperOver_ranksAllTeamsFromFirst() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.UNRESOLVED, null,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100), subEvent(NOW.plusSeconds(1), true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(2), true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(3), true, 100)))
                ));

        assertThat(standings).hasSize(3);
        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactly(alpha, beta, gamma);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3);
        assertThat(standings).allMatch(s -> s.placement() != null);
    }

    @Test
    void standings_fourTeamsAllTied_unresolvedNoWinner_allShareFirstPlace() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        UUID delta = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.UNRESOLVED, null,
                List.of(
                        teamStanding(alpha, "Alpha", List.of()),
                        teamStanding(beta, "Beta", List.of()),
                        teamStanding(gamma, "Gamma", List.of()),
                        teamStanding(delta, "Delta", List.of())
                ));

        assertThat(standings).hasSize(4);
        assertThat(standings).extracting(SuperOverStandingView::teamId)
                .containsExactlyInAnyOrder(alpha, beta, gamma, delta);
        assertThat(standings).extracting(SuperOverStandingView::teamId).doesNotHaveDuplicates();
        assertThat(standings).extracting(SuperOverStandingView::score).containsOnly(0);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsOnly(1);
    }

    @Test
    void standings_nonTerminalStatus_returnsEmpty() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.ACTIVE, null,
                List.of(teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100)))));

        assertThat(standings).isEmpty();
    }

    @Test
    void standings_nullSubmittedAtCorrectSubmission_isExcludedFromEvidence() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(null, true, 100)))
                ));

        SuperOverStandingView betaStanding = standings.stream()
                .filter(s -> s.teamId().equals(beta))
                .findFirst()
                .orElseThrow();
        assertThat(betaStanding.score()).isEqualTo(0);
        assertThat(betaStanding.placement()).isEqualTo(2);
    }

    @Test
    void standings_correctSubmissionAtOrAfterDeadline_isExcluded() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        Instant deadline = NOW.plusSeconds(30);

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(deadline, true, 100))), // at deadline
                        teamStanding(gamma, "Gamma", List.of(subEvent(deadline.plusSeconds(1), true, 100))) // after deadline
                ),
                deadline);

        SuperOverStandingView betaStanding = standings.stream().filter(s -> s.teamId().equals(beta)).findFirst().orElseThrow();
        SuperOverStandingView gammaStanding = standings.stream().filter(s -> s.teamId().equals(gamma)).findFirst().orElseThrow();
        assertThat(betaStanding.score()).isEqualTo(0);
        assertThat(gammaStanding.score()).isEqualTo(0);
        assertThat(betaStanding.placement()).isEqualTo(2);
        assertThat(gammaStanding.placement()).isEqualTo(2);
    }

    @Test
    void standings_validAcceptedCorrectSubmission_contributesScoreAndEarliestCorrectRanking() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        Instant deadline = NOW.plusSeconds(60);

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(10), true, 100))), // later valid correct
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(5), true, 100))) // earlier valid correct
                ),
                deadline);

        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactly(alpha, gamma, beta);
        assertThat(standings).extracting(SuperOverStandingView::score).containsExactly(100, 100, 100);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3);
    }

    @Test
    void standings_incorrectAcceptedSubmission_doesNotAffectCorrectCountOrEarliestCorrect() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();
        Instant deadline = NOW.plusSeconds(60);

        // Beta has an incorrect accepted submission (before deadline) plus a later correct one.
        // Gamma has one correct submission earlier than Beta's correct one. Incorrect must not
        // create earliest-correct evidence or correct-count advantage.
        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(1), false, 0), subEvent(NOW.plusSeconds(10), true, 100))),
                        teamStanding(gamma, "Gamma", List.of(subEvent(NOW.plusSeconds(5), true, 100)))
                ),
                deadline);

        SuperOverStandingView betaStanding = standings.stream().filter(s -> s.teamId().equals(beta)).findFirst().orElseThrow();
        SuperOverStandingView gammaStanding = standings.stream().filter(s -> s.teamId().equals(gamma)).findFirst().orElseThrow();
        assertThat(betaStanding.score()).isEqualTo(100);
        assertThat(gammaStanding.score()).isEqualTo(100);
        // Gamma's correct answer is earlier than Beta's correct answer; Beta's incorrect does not win tie-break.
        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactly(alpha, gamma, beta);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3);
    }

    @Test
    void standings_inconsistentWinnerNotParticipant_doesNotThrowOrInventRow() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID missingWinner = UUID.randomUUID();

        TieBreak tieBreak = newTieBreak(tieBreakId, TieBreakStatus.COMPLETED, competition);
        tieBreak.setCurrentQuestionNumber((short) 1);
        tieBreak.setDeadlineAt(NOW.plusSeconds(10_000));
        tieBreak.setWinnerTeam(team(missingWinner, "Ghost"));

        Team alphaTeam = team(alpha, "Alpha");
        Team betaTeam = team(beta, "Beta");
        List<TieBreakParticipant> participants = new ArrayList<>();
        for (Team t : List.of(alphaTeam, betaTeam)) {
            TieBreakParticipant p = BeanUtils.instantiateClass(TieBreakParticipant.class);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            p.setTieBreak(tieBreak);
            p.setTeam(t);
            participants.add(p);
        }
        TieBreakQuestion slot1 = slot(tieBreak, 1, NOW.plusSeconds(60));
        ReflectionTestUtils.setField(slot1, "id", UUID.randomUUID());

        Submission alphaSub = BeanUtils.instantiateClass(Submission.class);
        ReflectionTestUtils.setField(alphaSub, "team", alphaTeam);
        ReflectionTestUtils.setField(alphaSub, "isCorrect", true);
        ReflectionTestUtils.setField(alphaSub, "pointsAwarded", 100);
        ReflectionTestUtils.setField(alphaSub, "submittedAt", NOW);

        when(tieBreakRepository.findById(tieBreakId)).thenReturn(Optional.of(tieBreak));
        lenient().when(tieBreakParticipantRepository.findByTieBreakId(tieBreakId)).thenReturn(participants);
        lenient().when(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreakId)).thenReturn(List.of(slot1));
        lenient().when(submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot1.getId())).thenReturn(List.of(alphaSub));
        when(teamRepository.findById(alpha)).thenReturn(Optional.of(alphaTeam));
        when(tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreakId, alpha)).thenReturn(true);

        List<SuperOverStandingView> standings = service.getTeamView(alpha, tieBreakId).standings();

        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactlyInAnyOrder(alpha, beta);
        assertThat(standings).extracting(SuperOverStandingView::teamName).containsExactlyInAnyOrder("Alpha", "Beta");
        assertThat(standings).noneMatch(s -> s.teamId().equals(missingWinner));
        // Inconsistent COMPLETED state: do not fabricate a confirmed 1st place.
        assertThat(standings).extracting(SuperOverStandingView::placement).containsOnlyNulls();
    }

    @Test
    void settleExpiredSuperOverSlots_ignoresIneligibleSubmissionsWhenResolvingWinner() {
        UUID tieBreakId = UUID.randomUUID();
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        Instant deadline = NOW.minusSeconds(1); // expired

        TieBreak tieBreak = newTieBreak(tieBreakId, TieBreakStatus.ACTIVE, competition);
        tieBreak.setStartedAt(NOW.minusSeconds(120));
        tieBreak.setDeadlineAt(deadline);
        tieBreak.setCurrentQuestionNumber((short) 1);

        Team alphaTeam = team(teamA, "Alpha");
        Team betaTeam = team(teamB, "Beta");

        TieBreakParticipant pa = BeanUtils.instantiateClass(TieBreakParticipant.class);
        ReflectionTestUtils.setField(pa, "id", UUID.randomUUID());
        pa.setTieBreak(tieBreak);
        pa.setTeam(alphaTeam);
        TieBreakParticipant pb = BeanUtils.instantiateClass(TieBreakParticipant.class);
        ReflectionTestUtils.setField(pb, "id", UUID.randomUUID());
        pb.setTieBreak(tieBreak);
        pb.setTeam(betaTeam);

        TieBreakQuestion slot1 = slot(tieBreak, 1, deadline);
        ReflectionTestUtils.setField(slot1, "id", UUID.randomUUID());
        slot1.setStartedAt(NOW.minusSeconds(120));

        Submission valid = BeanUtils.instantiateClass(Submission.class);
        ReflectionTestUtils.setField(valid, "team", alphaTeam);
        ReflectionTestUtils.setField(valid, "isCorrect", true);
        ReflectionTestUtils.setField(valid, "pointsAwarded", 100);
        ReflectionTestUtils.setField(valid, "submittedAt", NOW.minusSeconds(30));

        Submission late = BeanUtils.instantiateClass(Submission.class);
        ReflectionTestUtils.setField(late, "team", betaTeam);
        ReflectionTestUtils.setField(late, "isCorrect", true);
        ReflectionTestUtils.setField(late, "pointsAwarded", 100);
        ReflectionTestUtils.setField(late, "submittedAt", deadline.plusSeconds(1)); // after deadline
        Submission nullTs = BeanUtils.instantiateClass(Submission.class);
        ReflectionTestUtils.setField(nullTs, "team", betaTeam);
        ReflectionTestUtils.setField(nullTs, "isCorrect", true);
        ReflectionTestUtils.setField(nullTs, "pointsAwarded", 100);
        ReflectionTestUtils.setField(nullTs, "submittedAt", null);

        when(tieBreakRepository.findAll()).thenReturn(List.of(tieBreak));
        when(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreakId)).thenReturn(List.of(slot1));
        when(tieBreakQuestionRepository.findByIdForUpdate(slot1.getId())).thenReturn(Optional.of(slot1));
        when(submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot1.getId())).thenReturn(List.of(valid, late, nullTs));
        when(tieBreakParticipantRepository.findByTieBreakId(tieBreakId)).thenReturn(List.of(pa, pb));
        when(teamRepository.findById(teamA)).thenReturn(Optional.of(alphaTeam));

        service.settleExpiredSuperOverSlots();

        assertThat(tieBreak.getStatus()).isEqualTo(TieBreakStatus.COMPLETED);
        assertThat(tieBreak.getWinnerTeam()).isEqualTo(alphaTeam);
    }

    @Test
    void settleExpiredSuperOverSlots_ignoresNonParticipantCorrectSubmissionWhenResolvingWinner() {
        UUID tieBreakId = UUID.randomUUID();
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        Instant deadline = NOW.minusSeconds(1); // expired

        TieBreak tieBreak = newTieBreak(tieBreakId, TieBreakStatus.ACTIVE, competition);
        tieBreak.setStartedAt(NOW.minusSeconds(120));
        tieBreak.setDeadlineAt(deadline);
        tieBreak.setCurrentQuestionNumber((short) 1);

        Team alphaTeam = team(teamA, "Alpha");
        Team betaTeam = team(teamB, "Beta");
        Team outsiderTeam = team(outsiderId, "Outsider");

        TieBreakParticipant pa = BeanUtils.instantiateClass(TieBreakParticipant.class);
        ReflectionTestUtils.setField(pa, "id", UUID.randomUUID());
        pa.setTieBreak(tieBreak);
        pa.setTeam(alphaTeam);
        TieBreakParticipant pb = BeanUtils.instantiateClass(TieBreakParticipant.class);
        ReflectionTestUtils.setField(pb, "id", UUID.randomUUID());
        pb.setTieBreak(tieBreak);
        pb.setTeam(betaTeam);

        TieBreakQuestion slot1 = slot(tieBreak, 1, deadline);
        ReflectionTestUtils.setField(slot1, "id", UUID.randomUUID());
        slot1.setStartedAt(NOW.minusSeconds(120));

        Submission valid = BeanUtils.instantiateClass(Submission.class);
        ReflectionTestUtils.setField(valid, "team", alphaTeam);
        ReflectionTestUtils.setField(valid, "isCorrect", true);
        ReflectionTestUtils.setField(valid, "pointsAwarded", 100);
        ReflectionTestUtils.setField(valid, "submittedAt", NOW.minusSeconds(30));

        Submission outsiderCorrect = BeanUtils.instantiateClass(Submission.class);
        ReflectionTestUtils.setField(outsiderCorrect, "team", outsiderTeam);
        ReflectionTestUtils.setField(outsiderCorrect, "isCorrect", true);
        ReflectionTestUtils.setField(outsiderCorrect, "pointsAwarded", 100);
        ReflectionTestUtils.setField(outsiderCorrect, "submittedAt", NOW.minusSeconds(40)); // earlier, but not a participant

        when(tieBreakRepository.findAll()).thenReturn(List.of(tieBreak));
        when(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreakId)).thenReturn(List.of(slot1));
        when(tieBreakQuestionRepository.findByIdForUpdate(slot1.getId())).thenReturn(Optional.of(slot1));
        when(submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot1.getId())).thenReturn(List.of(valid, outsiderCorrect));
        when(tieBreakParticipantRepository.findByTieBreakId(tieBreakId)).thenReturn(List.of(pa, pb));
        when(teamRepository.findById(teamA)).thenReturn(Optional.of(alphaTeam));

        service.settleExpiredSuperOverSlots();

        assertThat(tieBreak.getStatus()).isEqualTo(TieBreakStatus.COMPLETED);
        assertThat(tieBreak.getWinnerTeam()).isEqualTo(alphaTeam);
        assertThat(tieBreak.getWinnerTeam().getId()).isNotEqualTo(outsiderId);
    }

    @Test
    void standings_nonParticipantSubmission_doesNotAffectStandings() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();

        TieBreak tieBreak = newTieBreak(tieBreakId, TieBreakStatus.COMPLETED, competition);
        tieBreak.setCurrentQuestionNumber((short) 1);
        tieBreak.setDeadlineAt(NOW.plusSeconds(10_000));
        tieBreak.setWinnerTeam(team(alpha, "Alpha"));

        Team alphaTeam = team(alpha, "Alpha");
        Team betaTeam = team(beta, "Beta");
        Team outsiderTeam = team(outsider, "Outsider");

        List<TieBreakParticipant> participants = new ArrayList<>();
        for (Team t : List.of(alphaTeam, betaTeam)) {
            TieBreakParticipant p = BeanUtils.instantiateClass(TieBreakParticipant.class);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            p.setTieBreak(tieBreak);
            p.setTeam(t);
            participants.add(p);
        }

        TieBreakQuestion slot1 = slot(tieBreak, 1, NOW.plusSeconds(60));
        ReflectionTestUtils.setField(slot1, "id", UUID.randomUUID());
        TieBreakQuestion slot2 = slot(tieBreak, 2, NOW.plusSeconds(60));
        ReflectionTestUtils.setField(slot2, "id", UUID.randomUUID());

        Submission alphaSub = BeanUtils.instantiateClass(Submission.class);
        ReflectionTestUtils.setField(alphaSub, "team", alphaTeam);
        ReflectionTestUtils.setField(alphaSub, "isCorrect", true);
        ReflectionTestUtils.setField(alphaSub, "pointsAwarded", 100);
        ReflectionTestUtils.setField(alphaSub, "submittedAt", NOW);

        Submission outsiderSub = BeanUtils.instantiateClass(Submission.class);
        ReflectionTestUtils.setField(outsiderSub, "team", outsiderTeam);
        ReflectionTestUtils.setField(outsiderSub, "isCorrect", true);
        ReflectionTestUtils.setField(outsiderSub, "pointsAwarded", 100);
        ReflectionTestUtils.setField(outsiderSub, "submittedAt", NOW.plusSeconds(1));

        when(tieBreakRepository.findById(tieBreakId)).thenReturn(Optional.of(tieBreak));
        lenient().when(tieBreakParticipantRepository.findByTieBreakId(tieBreakId)).thenReturn(participants);
        lenient().when(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreakId))
                .thenReturn(List.of(slot1, slot2));
        lenient().when(submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot1.getId()))
                .thenReturn(List.of(alphaSub, outsiderSub));
        lenient().when(submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot2.getId()))
                .thenReturn(List.of());
        when(teamRepository.findById(alpha)).thenReturn(Optional.of(alphaTeam));
        when(tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreakId, alpha)).thenReturn(true);

        List<SuperOverStandingView> standings = service.getTeamView(alpha, tieBreakId).standings();

        assertThat(standings).hasSize(2);
        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactly(alpha, beta);
        assertThat(standings).extracting(SuperOverStandingView::score).containsExactly(100, 0);
        assertThat(standings).noneMatch(s -> s.teamId().equals(outsider));
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    private record WinningFixture(UUID round4Id, UUID teamA, UUID teamB) {
    }

    private void stubExistingAcceptedSubmission(
            UUID teamId, UUID tieBreakQuestionId, UUID questionId, UUID acceptedOptionId,
            UUID submissionId, Instant acceptedAt) {
        UUID tieBreakId = UUID.randomUUID();

        TieBreak tieBreak = mock(TieBreak.class);
        when(tieBreak.getId()).thenReturn(tieBreakId);
        when(tieBreak.getCompetition()).thenReturn(competition);

        Question question = question(questionId, QuestionStatus.PUBLISHED, NOW);
        QuestionOption acceptedOption = option(question, true);
        ReflectionTestUtils.setField(acceptedOption, "id", acceptedOptionId);

        TieBreakQuestion slot = mock(TieBreakQuestion.class);
        when(slot.getTieBreak()).thenReturn(tieBreak);
        when(slot.getQuestion()).thenReturn(question);

        when(tieBreakQuestionRepository.findById(tieBreakQuestionId)).thenReturn(Optional.of(slot));
        when(tieBreakQuestionRepository.findByIdForUpdate(tieBreakQuestionId)).thenReturn(Optional.of(slot));
        when(tieBreakRepository.findByIdForUpdate(tieBreakId)).thenReturn(Optional.of(tieBreak));

        Team activeTeam = mock(Team.class);
        when(activeTeam.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(activeTeam));
        when(tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreakId, teamId)).thenReturn(true);

        Submission prior = new Submission(
                activeTeam, question, acceptedOption, null, slot, acceptedAt, true, 100, acceptedAt);
        ReflectionTestUtils.setField(prior, "id", submissionId);
        when(submissionRepository.findByCompetitionIdAndTeamIdAndQuestionId(any(), any(), any())).thenReturn(Optional.of(prior));
    }

    private SuperOverCreationRequest request(UUID... teamIds) {
        return new SuperOverCreationRequest(COMPETITION_ID, List.of(teamIds), DURATION_SECONDS);
    }

    private TieBreak newTieBreak(UUID id, TieBreakStatus status, Competition competition) {
        TieBreak tb = BeanUtils.instantiateClass(TieBreak.class);
        ReflectionTestUtils.setField(tb, "id", id);
        tb.setStatus(status);
        tb.setCompetition(competition);
        return tb;
    }

    private SuperOverService newSuperOverService(Clock clock) {
        return new SuperOverService(
                tieBreakRepository, tieBreakQuestionRepository, tieBreakParticipantRepository,
                questionRepository, questionOptionRepository, submissionRepository, roundRepository,
                roundParticipationRepository, roundScoreRepository, teamRepository, competitionRepository,
                auditLogService, clock);
    }

    private TieBreakQuestion slot(TieBreak tieBreak, int number, Instant deadlineAt) {
        TieBreakQuestion slot = BeanUtils.instantiateClass(TieBreakQuestion.class);
        slot.setTieBreak(tieBreak);
        slot.setQuestionNumber((short) number);
        slot.setDurationSeconds(DURATION_SECONDS);
        slot.setDeadlineAt(deadlineAt);
        return slot;
    }

    private void givenCompetition() {
        when(competitionRepository.findById(COMPETITION_ID)).thenReturn(Optional.of(competition));
    }

    private UUID givenVerifiedRound4() {
        givenCompetition();
        when(tieBreakRepository.findByCompetitionId(COMPETITION_ID)).thenReturn(List.of());
        UUID round4Id = UUID.randomUUID();
        Round r4 = mockRound(4, RoundStatus.RESULTS_VERIFIED, round4Id);
        when(roundRepository.findByCompetitionIdAndRoundNumber(COMPETITION_ID, (short) 4)).thenReturn(Optional.of(r4));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(COMPETITION_ID)).thenReturn(List.of(r4));
        return round4Id;
    }

    private WinningFixture givenWinningTie() {
        UUID round4Id = givenVerifiedRound4();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        List<RoundParticipation> participations = List.of(participation(activeTeam(a)), participation(activeTeam(b)));
        List<RoundScore> scores = List.of(score(activeTeam(a), 1000, 5), score(activeTeam(b), 1000, 5));
        when(roundParticipationRepository.findByRoundIdAndEligibilityStatus(round4Id, EligibilityStatus.ELIGIBLE))
                .thenReturn(participations);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round4Id)).thenReturn(scores);
        return new WinningFixture(round4Id, a, b);
    }

    private RoundParticipation participation(Team team) {
        RoundParticipation participation = mock(RoundParticipation.class);
        lenient().when(participation.getTeam()).thenReturn(team);
        return participation;
    }

    private Round mockRound(int number, RoundStatus status, UUID roundId) {
        Round round = mock(Round.class);
        lenient().when(round.getId()).thenReturn(roundId);
        lenient().when(round.getRoundNumber()).thenReturn((short) number);
        lenient().when(round.getStatus()).thenReturn(status);
        lenient().when(round.getCompetition()).thenReturn(competition);
        return round;
    }

    private RoundScore score(Team team, int points, int correctAnswers) {
        RoundScore score = mock(RoundScore.class);
        lenient().when(score.getTeam()).thenReturn(team);
        lenient().when(score.getTotalPoints()).thenReturn(points);
        lenient().when(score.getCorrectAnswers()).thenReturn(correctAnswers);
        return score;
    }

    private Team activeTeam(UUID teamId) {
        Team team = mock(Team.class);
        lenient().when(team.getId()).thenReturn(teamId);
        lenient().when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        lenient().when(team.getTeamName()).thenReturn("Team-" + teamId);
        return team;
    }

    private Team team(UUID id, String name) {
        Team team = mock(Team.class);
        lenient().when(team.getId()).thenReturn(id);
        lenient().when(team.getTeamName()).thenReturn(name);
        lenient().when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        return team;
    }

    private TeamStanding teamStanding(UUID teamId, String teamName, List<SubEvent> submissions) {
        return new TeamStanding(teamId, teamName, submissions);
    }

    private SubEvent subEvent(Instant submittedAt, boolean isCorrect, Integer pointsAwarded) {
        return new SubEvent(submittedAt, isCorrect, pointsAwarded);
    }

    /**
     * Builds a terminal Super Over with participants, slots and submissions, then returns the
     * computed standings via the public {@code getTeamView} path. All submissions are placed on
     * the first slot; the second slot is empty.
     */
    @Test
    void standings_rankingUsesCorrectAnswerCountOverInconsistentPointsAwarded() {
        // Regression: pointsAwarded are inconsistent/noisy, but ranking must follow
        // correct-answer count then earliest accepted correct submission (winner rules).
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID gamma = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, alpha,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        // Beta: fewer correct answers but inflated points.
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(1), true, 500))),
                        // Gamma: more correct answers but null/zeroed points.
                        teamStanding(gamma, "Gamma", List.of(
                                subEvent(NOW.plusSeconds(2), true, null),
                                subEvent(NOW.plusSeconds(3), true, 0)))
                ));

        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactly(alpha, gamma, beta);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsExactly(1, 2, 3);
        SuperOverStandingView gammaStanding = standings.stream().filter(s -> s.teamId().equals(gamma)).findFirst().orElseThrow();
        SuperOverStandingView betaStanding = standings.stream().filter(s -> s.teamId().equals(beta)).findFirst().orElseThrow();
        assertThat(gammaStanding.score()).isEqualTo(0); // preserved as-is; does not drive ranking
        assertThat(betaStanding.score()).isEqualTo(500);
    }

    @Test
    void standings_completedWithNullWinner_doesNotFabricateFirstPlace() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.COMPLETED, null,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(1), true, 100)))
                ));

        assertThat(standings).hasSize(2);
        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactlyInAnyOrder(alpha, beta);
        assertThat(standings).extracting(SuperOverStandingView::teamName).containsExactlyInAnyOrder("Alpha", "Beta");
        assertThat(standings).extracting(SuperOverStandingView::score).containsExactlyInAnyOrder(100, 100);
        assertThat(standings).extracting(SuperOverStandingView::placement).containsOnlyNulls();
    }

    @Test
    void standings_completedWithWinnerNotParticipant_doesNotFabricateFirstPlace() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();
        UUID missingWinner = UUID.randomUUID();

        TieBreak tieBreak = newTieBreak(tieBreakId, TieBreakStatus.COMPLETED, competition);
        tieBreak.setCurrentQuestionNumber((short) 1);
        tieBreak.setDeadlineAt(NOW.plusSeconds(10_000));
        tieBreak.setWinnerTeam(team(missingWinner, "Ghost"));

        Team alphaTeam = team(alpha, "Alpha");
        Team betaTeam = team(beta, "Beta");
        List<TieBreakParticipant> participants = new ArrayList<>();
        for (Team t : List.of(alphaTeam, betaTeam)) {
            TieBreakParticipant p = BeanUtils.instantiateClass(TieBreakParticipant.class);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            p.setTieBreak(tieBreak);
            p.setTeam(t);
            participants.add(p);
        }
        TieBreakQuestion slot1 = slot(tieBreak, 1, NOW.plusSeconds(60));
        ReflectionTestUtils.setField(slot1, "id", UUID.randomUUID());

        Submission alphaSub = BeanUtils.instantiateClass(Submission.class);
        ReflectionTestUtils.setField(alphaSub, "team", alphaTeam);
        ReflectionTestUtils.setField(alphaSub, "isCorrect", true);
        ReflectionTestUtils.setField(alphaSub, "pointsAwarded", 100);
        ReflectionTestUtils.setField(alphaSub, "submittedAt", NOW);

        when(tieBreakRepository.findById(tieBreakId)).thenReturn(Optional.of(tieBreak));
        lenient().when(tieBreakParticipantRepository.findByTieBreakId(tieBreakId)).thenReturn(participants);
        lenient().when(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreakId)).thenReturn(List.of(slot1));
        lenient().when(submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot1.getId())).thenReturn(List.of(alphaSub));
        when(teamRepository.findById(alpha)).thenReturn(Optional.of(alphaTeam));
        when(tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreakId, alpha)).thenReturn(true);

        List<SuperOverStandingView> standings = service.getTeamView(alpha, tieBreakId).standings();

        assertThat(standings).hasSize(2);
        assertThat(standings).extracting(SuperOverStandingView::teamId).containsExactlyInAnyOrder(alpha, beta);
        assertThat(standings).noneMatch(s -> s.teamId().equals(missingWinner));
        assertThat(standings).extracting(SuperOverStandingView::placement).containsOnlyNulls();
        // participant data preserved
        assertThat(standings).extracting(SuperOverStandingView::teamName).containsExactlyInAnyOrder("Alpha", "Beta");
    }

    @Test
    void standings_nullDeadline_doesNotCountSubmissionsAsEligible() {
        UUID tieBreakId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID beta = UUID.randomUUID();

        List<SuperOverStandingView> standings = givenStandings(
                tieBreakId, TieBreakStatus.UNRESOLVED, null,
                List.of(
                        teamStanding(alpha, "Alpha", List.of(subEvent(NOW, true, 100))),
                        teamStanding(beta, "Beta", List.of(subEvent(NOW.plusSeconds(1), true, 100)))
                ),
                null /* deadline missing */);

        assertThat(standings).hasSize(2);
        assertThat(standings).extracting(SuperOverStandingView::score).containsOnly(0);
        // No confirmed ranking evidence; unresolved with no eligible evidence shares placement.
        assertThat(standings).extracting(SuperOverStandingView::placement).containsOnly(1);
    }

    private List<SuperOverStandingView> givenStandings(
            UUID tieBreakId, TieBreakStatus status, UUID winnerTeamId, List<TeamStanding> teams) {
        return givenStandings(tieBreakId, status, winnerTeamId, teams, NOW.plusSeconds(10_000));
    }

    private List<SuperOverStandingView> givenStandings(
            UUID tieBreakId, TieBreakStatus status, UUID winnerTeamId, List<TeamStanding> teams, Instant deadline) {

        TieBreak tieBreak = newTieBreak(tieBreakId, status, competition);
        tieBreak.setCurrentQuestionNumber((short) 1);
        tieBreak.setDeadlineAt(deadline);
        if (winnerTeamId != null) {
            tieBreak.setWinnerTeam(teamById(teams, winnerTeamId));
        }

        List<TieBreakParticipant> participants = new ArrayList<>();
        Map<UUID, Team> teamMap = new HashMap<>();
        for (TeamStanding ts : teams) {
            Team t = team(ts.teamId(), ts.teamName());
            teamMap.put(ts.teamId(), t);
            TieBreakParticipant p = BeanUtils.instantiateClass(TieBreakParticipant.class);
            ReflectionTestUtils.setField(p, "id", UUID.randomUUID());
            p.setTieBreak(tieBreak);
            p.setTeam(t);
            participants.add(p);
        }

        TieBreakQuestion slot1 = slot(tieBreak, 1, NOW);
        ReflectionTestUtils.setField(slot1, "id", UUID.randomUUID());
        TieBreakQuestion slot2 = slot(tieBreak, 2, NOW);
        ReflectionTestUtils.setField(slot2, "id", UUID.randomUUID());
        List<TieBreakQuestion> slots = List.of(slot1, slot2);

        List<Submission> slot1Submissions = new ArrayList<>();
        for (TeamStanding ts : teams) {
            Team t = teamMap.get(ts.teamId());
            for (SubEvent se : ts.submissions()) {
                Submission sub = BeanUtils.instantiateClass(Submission.class);
                ReflectionTestUtils.setField(sub, "team", t);
                ReflectionTestUtils.setField(sub, "isCorrect", se.isCorrect());
                ReflectionTestUtils.setField(sub, "pointsAwarded", se.pointsAwarded());
                ReflectionTestUtils.setField(sub, "submittedAt", se.submittedAt());
                slot1Submissions.add(sub);
            }
        }

        when(tieBreakRepository.findById(tieBreakId)).thenReturn(Optional.of(tieBreak));
        // Participant/question/submission lookups are only reached for terminal statuses.
        lenient().when(tieBreakParticipantRepository.findByTieBreakId(tieBreakId)).thenReturn(participants);
        lenient().when(tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreakId))
                .thenReturn(slots);
        lenient().when(submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot1.getId()))
                .thenReturn(slot1Submissions);
        lenient().when(submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot2.getId()))
                .thenReturn(List.of());
        Team firstTeam = teamMap.get(teams.get(0).teamId());
        when(teamRepository.findById(firstTeam.getId())).thenReturn(Optional.of(firstTeam));
        when(tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreakId, firstTeam.getId()))
                .thenReturn(true);

        return service.getTeamView(firstTeam.getId(), tieBreakId).standings();
    }

    private Team teamById(List<TeamStanding> teams, UUID teamId) {
        return teams.stream()
                .filter(ts -> ts.teamId().equals(teamId))
                .map(ts -> team(ts.teamId(), ts.teamName()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown team: " + teamId));
    }

    private Question question(UUID id, QuestionStatus status, Instant createdAt) {
        Question question = BeanUtils.instantiateClass(Question.class);
        ReflectionTestUtils.setField(question, "id", id);
        question.setQuestionScope(QuestionScope.SUPER_OVER);
        question.setQuestionText("Super Over question " + id);
        question.setContentFormat(ContentFormat.PLAIN_TEXT);
        question.setDifficulty(QuestionDifficulty.HARD);
        question.setPoints(0);
        question.setStatus(status);
        question.setCreatedAt(createdAt);
        question.setUpdatedAt(createdAt);
        return question;
    }

    private QuestionOption option(Question question, boolean correct) {
        QuestionOption option = BeanUtils.instantiateClass(QuestionOption.class);
        ReflectionTestUtils.setField(option, "id", UUID.randomUUID());
        option.setQuestion(question);
        option.setOptionLabel(OptionLabel.A);
        option.setOptionText("option");
        option.setContentFormat(ContentFormat.PLAIN_TEXT);
        option.setIsCorrect(correct);
        option.setCreatedAt(NOW);
        return option;
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advanceSeconds(long seconds) {
            instant = instant.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
