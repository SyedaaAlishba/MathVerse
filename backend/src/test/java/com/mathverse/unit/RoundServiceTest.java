package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.ForbiddenOperationException;
import org.mockito.ArgumentMatcher;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundTimerAdjustmentResponse;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundService;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.scoring.ScoreEvent;
import com.mathverse.scoring.ScoreEventRepository;
import com.mathverse.submission.Submission;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.superover.SuperOverService;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakQuestion;
import com.mathverse.superover.TieBreakParticipant;
import com.mathverse.superover.TieBreakParticipantRepository;
import com.mathverse.superover.TieBreakQuestionRepository;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.audit.AuditLogService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

/** Meaningful unit tests for RoundService lifecycle operations. Tests actual business rules with Mockito strict mode. */
@ExtendWith(MockitoExtension.class)
class RoundServiceTest {

    @Mock private RoundRepository roundRepository;
    @Mock private AdminUserRepository adminUserRepository;
    @Mock private CompetitionRepository competitionRepository;
    @Mock private QuestionRepository questionRepository;
    @Mock private QuestionOptionRepository questionOptionRepository;
    @Mock private QuestionService questionService;
    @Mock private AuditLogService auditLogService;
    @Mock private TeamRepository teamRepository;
    @Mock private ScoreEventRepository scoreEventRepository;
    @Mock private RoundScoreRepository roundScoreRepository;
    @Mock private SubmissionRepository submissionRepository;
    @Mock private QualificationRepository qualificationRepository;
    @Mock private RoundParticipationRepository roundParticipationRepository;
    @Mock private TieBreakRepository tieBreakRepository;
    @Mock private TieBreakQuestionRepository tieBreakQuestionRepository;
    @Mock private TieBreakParticipantRepository tieBreakParticipantRepository;
    @Mock private SuperOverService superOverService;

    @Mock AdminUser adminUser;

    @InjectMocks private RoundService roundService;

    // ==================== test fixtures ====================

    private static <T> T newEntity(Class<T> type) {
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to instantiate " + type.getName(), e);
        }
    }

    private static Round roundWith(UUID id, RoundStatus status) {
        Round round = newEntity(Round.class);
        ReflectionTestUtils.setField(round, "id", id);
        round.setStatus(status);
        return round;
    }

    private static Competition competitionWithId(UUID id) {
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(id);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        return competition;
    }

    private static Question mainQuestion(QuestionDifficulty difficulty) {
        Question question = newEntity(Question.class);
        question.setQuestionScope(QuestionScope.MAIN);
        question.setDifficulty(difficulty);
        question.setStatus(QuestionStatus.READY);
        return question;
    }

    private static List<Question> nineMainQuestions() {
        List<Question> questions = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            questions.add(mainQuestion(QuestionDifficulty.EASY));
            questions.add(mainQuestion(QuestionDifficulty.MEDIUM));
            questions.add(mainQuestion(QuestionDifficulty.HARD));
        }
        return questions;
    }

    private void stubReadyMainQuestions(UUID roundId, List<Question> questions) {
        when(questionRepository.findByRoundId(roundId)).thenReturn(questions);
    }

    private void stubActiveAdmin() {
        when(adminUser.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
    }

    // ==================== startRound tests ====================

    @Test
    void startRound_Round1_immediatelyStarts() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setRoundName("Round 1");
        round.setDurationSeconds(900);

        stubReadyMainQuestions(roundId, nineMainQuestions());

        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(teamRepository.findActiveTeamsForCompetition(competitionId)).thenReturn(List.of(team));
        when(roundScoreRepository.findByRoundIdAndTeamId(roundId, teamId)).thenReturn(Optional.empty());
        stubActiveAdmin();

        Round result = roundService.startRound(roundId, adminUser);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        assertThat(result.getStartedAt()).isNotNull();
        assertThat(result.getDeadlineAt()).isEqualTo(result.getStartedAt().plusSeconds(900));
        assertThat(result.getPausedAt()).isNull();
        assertThat(result.getRemainingSecondsAtPause()).isNull();
        assertThat(result.getClosedAt()).isNull();
        assertThat(result.getResultsVerifiedAt()).isNull();
        assertThat(result.getResultsPublishedAt()).isNull();

        verify(questionService).publishMainRoundQuestions(roundId, adminUser);
        verify(roundScoreRepository).save(argThat(roundScore ->
                roundScore.getRound() == round
                        && roundScore.getTeam() == team
                        && roundScore.getTotalPoints() == 0
                        && roundScore.getCorrectAnswers() == 0
                        && roundScore.getSubmittedAnswers() == 0
                        && roundScore.getUpdatedAt() != null));
        verify(auditLogService).recordAdminEvent(
                eq(adminUser), eq("ROUND_STARTED"), eq("ROUND"), eq(roundId), argThat(anyMapWithSize(2))
        );
    }

    @Test
    void startRound_Round1_onlyEligibleTeamsReceiveScoreAndParticipation_forThisCompetition() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        UUID eligibleTeamId = UUID.randomUUID();
        UUID otherCompetitionTeamId = UUID.randomUUID(); // not returned by findActiveTeamsForCompetition

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(900);
        stubReadyMainQuestions(roundId, nineMainQuestions());

        Team eligibleTeam = mock(Team.class);
        when(eligibleTeam.getId()).thenReturn(eligibleTeamId);
        when(eligibleTeam.getStatus()).thenReturn(TeamStatus.ACTIVE);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(teamRepository.findActiveTeamsForCompetition(competitionId)).thenReturn(List.of(eligibleTeam));
        when(roundScoreRepository.findByRoundIdAndTeamId(roundId, eligibleTeamId)).thenReturn(Optional.empty());
        stubActiveAdmin();

        roundService.startRound(roundId, adminUser);

        verify(roundScoreRepository).save(argThat(rs -> rs.getTeam() == eligibleTeam));
        verify(roundScoreRepository, never()).save(argThat(rs ->
                rs.getTeam() != null && otherCompetitionTeamId.equals(rs.getTeam().getId())));
        verify(roundParticipationRepository).insertEligibleIfAbsent(
                any(UUID.class), eq(roundId), eq(eligibleTeamId), any(), any());
        verify(roundParticipationRepository, never()).insertEligibleIfAbsent(
                any(UUID.class), eq(roundId), eq(otherCompetitionTeamId), any(), any());
    }

    @Test
    void startRound_Round1_existingRoundScore_doesNotCreateDuplicate() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setRoundName("Round 1");
        round.setDurationSeconds(900);

        stubReadyMainQuestions(roundId, nineMainQuestions());

        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        RoundScore existingScore = mock(RoundScore.class);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(teamRepository.findActiveTeamsForCompetition(competitionId)).thenReturn(List.of(team));
        when(roundScoreRepository.findByRoundIdAndTeamId(roundId, teamId)).thenReturn(Optional.of(existingScore));
        stubActiveAdmin();

        Round result = roundService.startRound(roundId, adminUser);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        verify(roundScoreRepository, never()).save(any(RoundScore.class));
        verify(questionService).publishMainRoundQuestions(roundId, adminUser);
    }

    @Test
    void startRound_Round2PreviousNotPublished_throwsInvalidStateTransition() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 2);

        Round prevRound = roundWith(UUID.randomUUID(), RoundStatus.RESULTS_PENDING);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 1))
                .thenReturn(Optional.of(prevRound));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("Previous round 1 must be RESULTS_PUBLISHED");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.status().is4xxClientError()).isTrue();
        assertThat(ex.code()).isEqualTo("INVALID_STATE_TRANSITION");
        verify(roundRepository, never()).save(any());
    }

    @Test
    void startRound_Round4PreviousNotPublished_throwsInvalidStateTransition() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 4);

        Round prevRound = roundWith(UUID.randomUUID(), RoundStatus.RESULTS_VERIFIED);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 3))
                .thenReturn(Optional.of(prevRound));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("Previous round 3 must be RESULTS_PUBLISHED");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
    }

    @Test
    void startRound_Round2_doesNotSeedAllActiveTeams() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 2);
        round.setRoundName("Round 2");
        round.setDurationSeconds(1500);

        Round prevRound = roundWith(UUID.randomUUID(), RoundStatus.RESULTS_PUBLISHED);
        stubReadyMainQuestions(roundId, nineMainQuestions());

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 1))
                .thenReturn(Optional.of(prevRound));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        Round result = roundService.startRound(roundId, adminUser);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        verify(questionService).publishMainRoundQuestions(roundId, adminUser);
        verifyNoInteractions(teamRepository);
        verifyNoInteractions(roundScoreRepository);
    }

    @Test
    void startRound_Round4_doesNotSeedAllActiveTeams() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 4);
        round.setRoundName("Round 4");
        round.setDurationSeconds(900);

        Round prevRound = roundWith(UUID.randomUUID(), RoundStatus.RESULTS_PUBLISHED);
        stubReadyMainQuestions(roundId, nineMainQuestions());

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 3))
                .thenReturn(Optional.of(prevRound));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        Round result = roundService.startRound(roundId, adminUser);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        verify(questionService).publishMainRoundQuestions(roundId, adminUser);
        verifyNoInteractions(teamRepository);
        verifyNoInteractions(roundScoreRepository);
    }

    @Test
    void startRound_withInactiveAdmin_throws() {
        AdminUser inactiveAdmin = mock(AdminUser.class);
        when(inactiveAdmin.getStatus()).thenReturn(AdminUserStatus.INACTIVE);

        ForbiddenOperationException ex = assertThrows(ForbiddenOperationException.class,
                () -> roundService.startRound(UUID.randomUUID(), inactiveAdmin));

        assertThat(ex.getMessage()).contains("Authorized active Admin is required");
        verifyNoInteractions(roundRepository);
    }

    @Test
    void startRound_wrongQuestionDistribution_throws() {
        UUID roundId = UUID.randomUUID();

        Round round = roundWith(roundId, RoundStatus.READY);
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(900);

        List<Question> nineEasyQuestions = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            nineEasyQuestions.add(mainQuestion(QuestionDifficulty.EASY));
        }
        stubReadyMainQuestions(roundId, nineEasyQuestions);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("3 EASY, 3 MEDIUM, and 3 HARD");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.code()).isEqualTo("INVALID_STATE_TRANSITION");
        verify(roundRepository, never()).save(any());
    }

    @Test
    void startRound_roundNumberOutOfRange_throws() {
        UUID roundId = UUID.randomUUID();

        Round round = roundWith(roundId, RoundStatus.READY);
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        round.setCompetition(competition);
        round.setRoundNumber((short) 5);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidRequestException ex = assertThrows(InvalidRequestException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("Round number must be between 1 and 4");
        verify(roundRepository, never()).save(any());
    }

    @Test
    void startRound_Round1ValidQuestions_publishesAndStarts() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(900);

        stubReadyMainQuestions(roundId, nineMainQuestions());

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(teamRepository.findActiveTeamsForCompetition(competitionId)).thenReturn(List.of());
        stubActiveAdmin();

        Round result = roundService.startRound(roundId, adminUser);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        verify(questionRepository).findByRoundId(roundId);
        verify(questionService).publishMainRoundQuestions(roundId, adminUser);
    }

    @Test
    void startRound_roundNotReady_throwsConflictBeforeActivation() {
        UUID roundId = UUID.randomUUID();
        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(900);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verifyNoInteractions(questionRepository, questionService);
        verify(roundRepository, never()).save(any());
    }

    // ---- F-10: competition status validation ----

    @Test
    void startRound_competitionNotStarted_throwsInvalidStateTransition() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        Mockito.lenient().when(competition.getId()).thenReturn(competitionId);
        Mockito.lenient().when(competition.getStatus()).thenReturn(CompetitionStatus.NOT_STARTED);

        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(900);

        Mockito.lenient().when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        Mockito.lenient().when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Mockito.lenient().when(teamRepository.findActiveTeamsForCompetition(competitionId)).thenReturn(List.of());
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("must be ACTIVE");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
        verify(questionService, never()).publishMainRoundQuestions(roundId, adminUser);
    }

    @Test
    void startRound_competitionCompleted_throwsInvalidStateTransition() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        Mockito.lenient().when(competition.getId()).thenReturn(competitionId);
        Mockito.lenient().when(competition.getStatus()).thenReturn(CompetitionStatus.COMPLETED);

        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(900);

        Mockito.lenient().when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        Mockito.lenient().when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Mockito.lenient().when(teamRepository.findActiveTeamsForCompetition(competitionId)).thenReturn(List.of());
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("must be ACTIVE");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
        verify(questionService, never()).publishMainRoundQuestions(roundId, adminUser);
    }

    @Test
    void startRound_competitionArchived_throwsInvalidStateTransition() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        Mockito.lenient().when(competition.getId()).thenReturn(competitionId);
        Mockito.lenient().when(competition.getStatus()).thenReturn(CompetitionStatus.ARCHIVED);

        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(900);

        Mockito.lenient().when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        Mockito.lenient().when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Mockito.lenient().when(teamRepository.findActiveTeamsForCompetition(competitionId)).thenReturn(List.of());
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("must be ACTIVE");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
        verify(questionService, never()).publishMainRoundQuestions(roundId, adminUser);
    }

    @Test
    void startRound_competitionActive_allowsStart() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(competitionId);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);

        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(900);
        stubReadyMainQuestions(roundId, nineMainQuestions());

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(teamRepository.findActiveTeamsForCompetition(competitionId)).thenReturn(List.of());
        stubActiveAdmin();

        Round result = roundService.startRound(roundId, adminUser);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        assertThat(result.getStartedAt()).isNotNull();
        verify(questionService).publishMainRoundQuestions(roundId, adminUser);
    }

    @Test
    void startRound_missingRequiredQuestions_throwsConflictBeforeActivation() {
        UUID roundId = UUID.randomUUID();
        Round round = roundWith(roundId, RoundStatus.READY);
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(900);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubReadyMainQuestions(roundId, List.of());
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("exactly 9 READY questions");
        verifyNoInteractions(questionService);
        verify(roundRepository, never()).save(any());
    }

    @Test
    void startRound_durationNotPositive_throwsConflictBeforeActivation() {
        UUID roundId = UUID.randomUUID();
        Round round = roundWith(roundId, RoundStatus.READY);
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        round.setDurationSeconds(0);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubReadyMainQuestions(roundId, nineMainQuestions());
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("duration must be positive");
        verifyNoInteractions(questionService);
        verify(roundRepository, never()).save(any());
    }

    @Test
    void startRound_wrongDurationForRound1_throws() {
        UUID roundId = UUID.randomUUID();
        Round round = roundWith(roundId, RoundStatus.READY);
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        round.setCompetition(competition);
        round.setRoundNumber((short) 1);
        // Round 1 must be 900s; 1500s is R2/R3 duration.
        round.setDurationSeconds(1500);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubReadyMainQuestions(roundId, nineMainQuestions());
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("Round 1 duration must be exactly 900s");
        assertThat(ex.getMessage()).contains("configured duration 1500s is not allowed");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.code()).isEqualTo("INVALID_STATE_TRANSITION");
        verifyNoInteractions(questionService);
        verify(roundRepository, never()).save(any());
    }

    @Test
    void startRound_wrongDurationForRound2_throws() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 2);
        // Round 2 must be 1500s; 900s is R1/R4 duration.
        round.setDurationSeconds(900);
        Round prevRound = roundWith(UUID.randomUUID(), RoundStatus.RESULTS_PUBLISHED);
        stubReadyMainQuestions(roundId, nineMainQuestions());

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 1))
                .thenReturn(Optional.of(prevRound));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("Round 2 duration must be exactly 1500s");
        assertThat(ex.getMessage()).contains("configured duration 900s is not allowed");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
    }

    @Test
    void startRound_wrongDurationForRound3_throws() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 3);
        // Round 3 must be 1500s.
        round.setDurationSeconds(900);
        Round prevRound = roundWith(UUID.randomUUID(), RoundStatus.RESULTS_PUBLISHED);
        stubReadyMainQuestions(roundId, nineMainQuestions());

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2))
                .thenReturn(Optional.of(prevRound));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("Round 3 duration must be exactly 1500s");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
    }

    @Test
    void startRound_wrongDurationForRound4_throws() {
        UUID roundId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        Competition competition = competitionWithId(competitionId);
        Round round = roundWith(roundId, RoundStatus.READY);
        round.setCompetition(competition);
        round.setRoundNumber((short) 4);
        // Round 4 must be 900s; 1500s is R2/R3 duration.
        round.setDurationSeconds(1500);
        Round prevRound = roundWith(UUID.randomUUID(), RoundStatus.RESULTS_PUBLISHED);
        stubReadyMainQuestions(roundId, nineMainQuestions());

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 3))
                .thenReturn(Optional.of(prevRound));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.startRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("Round 4 duration must be exactly 900s");
        assertThat(ex.getMessage()).contains("configured duration 1500s is not allowed");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
    }

    // ==================== adjustRoundTimer tests ====================

    @Test
    void adjustRoundTimer_activeRound_updatesDeadline() {
        UUID roundId = UUID.randomUUID();
        Instant originalDeadline = Instant.now().plusSeconds(3600);

        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setDeadlineAt(originalDeadline);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        RoundTimerAdjustmentResponse result = roundService.adjustRoundTimer(
                roundId, 300, "time extension", adminUser);

        assertThat(result.roundId()).isEqualTo(roundId);
        assertThat(result.status()).isEqualTo("ADJUSTED");
        assertThat(result.previousDeadlineAt()).isEqualTo(originalDeadline);
        assertThat(result.newDeadlineAt()).isEqualTo(originalDeadline.plusSeconds(300));
        assertThat(result.adjustmentSeconds()).isEqualTo(300);
        assertThat(result.adjustedAt()).isNotNull();
        assertThat(round.getDeadlineAt()).isEqualTo(originalDeadline.plusSeconds(300));
        verify(roundRepository).save(round);
        verify(auditLogService).recordAdminEvent(
                eq(adminUser), eq("ROUND_TIMER_ADJUSTED"), eq("ROUND"), eq(roundId), argThat(details ->
                        details.size() == 7
                                && details.get("reason").equals("time extension")
                                && details.get("adjustment_seconds").equals(300)
                                && details.get("previous_deadline_at").equals(originalDeadline.toString())
                                && details.get("new_deadline_at").equals(originalDeadline.plusSeconds(300).toString())
                                && details.get("adjusted_at") != null)
        );
    }

    @Test
    void adjustRoundTimer_pausedRound_updatesRemainingSeconds() {
        UUID roundId = UUID.randomUUID();

        Round round = roundWith(roundId, RoundStatus.PAUSED);
        round.setRemainingSecondsAtPause(0);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        RoundTimerAdjustmentResponse result = roundService.adjustRoundTimer(
                roundId, 300, "time extension", adminUser);

        assertThat(result.status()).isEqualTo("ADJUSTED");
        assertThat(result.adjustmentSeconds()).isEqualTo(300);
        assertThat(result.previousDeadlineAt()).isEqualTo(result.adjustedAt());
        assertThat(result.newDeadlineAt()).isEqualTo(result.adjustedAt().plusSeconds(300));
        assertThat(round.getStatus()).isEqualTo(RoundStatus.PAUSED);
        assertThat(round.getRemainingSecondsAtPause()).isEqualTo(300);
        verify(roundRepository).save(argThat(r -> r.getRemainingSecondsAtPause() == 300));
        verify(auditLogService).recordAdminEvent(
                eq(adminUser), eq("ROUND_TIMER_ADJUSTED"), eq("ROUND"), eq(roundId), argThat(details ->
                        details.get("reason").equals("time extension"))
        );
    }

    @Test
    void adjustRoundTimer_missingAdjustment_rejected() {
        stubActiveAdmin();

        InvalidRequestException ex = assertThrows(InvalidRequestException.class,
                () -> roundService.adjustRoundTimer(UUID.randomUUID(), null, null, adminUser));

        assertThat(ex.getMessage()).contains("adjustmentSeconds").contains("required");
        assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(roundRepository, auditLogService);
    }

    @Test
    void adjustRoundTimer_zeroAdjustment_rejected() {
        stubActiveAdmin();

        InvalidRequestException ex = assertThrows(InvalidRequestException.class,
                () -> roundService.adjustRoundTimer(UUID.randomUUID(), 0, null, adminUser));

        assertThat(ex.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(roundRepository, auditLogService);
    }

    @Test
    void adjustRoundTimer_negativeAdjustment_appliesWhenDeadlineRemainsSafe() {
        UUID roundId = UUID.randomUUID();
        Instant originalDeadline = Instant.now().plusSeconds(3600);
        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setDeadlineAt(originalDeadline);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        RoundTimerAdjustmentResponse result = roundService.adjustRoundTimer(
                roundId, -30, "approved recovery", adminUser);
        assertThat(result.newDeadlineAt()).isEqualTo(originalDeadline.minusSeconds(30));
        assertThat(result.adjustmentSeconds()).isEqualTo(-30);
        assertThat(round.getDeadlineAt()).isEqualTo(originalDeadline.minusSeconds(30));
        verify(auditLogService).recordAdminEvent(eq(adminUser), eq("ROUND_TIMER_ADJUSTED"),
                eq("ROUND"), eq(roundId), argThat(details -> details.get("adjustment_seconds").equals(-30)
                        && details.get("reason").equals("approved recovery")));
    }

    @Test
    void adjustRoundTimer_negativeAdjustmentCannotMoveActiveDeadlineIntoPast() {
        UUID roundId = UUID.randomUUID();
        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setDeadlineAt(Instant.now().plusSeconds(10));
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidRequestException ex = assertThrows(InvalidRequestException.class,
                () -> roundService.adjustRoundTimer(roundId, -11, "approved recovery", adminUser));

        assertThat(ex.getMessage()).contains("unsafe past time");
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void adjustRoundTimer_negativeAdjustmentCannotMakePausedTimeNegative() {
        UUID roundId = UUID.randomUUID();
        Round round = roundWith(roundId, RoundStatus.PAUSED);
        round.setRemainingSecondsAtPause(20);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidRequestException ex = assertThrows(InvalidRequestException.class,
                () -> roundService.adjustRoundTimer(roundId, -21, "approved recovery", adminUser));

        assertThat(ex.getMessage()).contains("negative remaining round time");
        assertThat(round.getRemainingSecondsAtPause()).isEqualTo(20);
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void adjustRoundTimer_missingReason_accepted() {
        UUID roundId = UUID.randomUUID();
        Instant originalDeadline = Instant.now().plusSeconds(3600);
        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setDeadlineAt(originalDeadline);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        RoundTimerAdjustmentResponse result = roundService.adjustRoundTimer(roundId, 300, null, adminUser);

        assertThat(result.newDeadlineAt()).isEqualTo(originalDeadline.plusSeconds(300));
        verify(roundRepository).save(round);
        verify(auditLogService).recordAdminEvent(
                eq(adminUser), eq("ROUND_TIMER_ADJUSTED"), eq("ROUND"), eq(roundId), argThat(details ->
                        !details.containsKey("reason"))
        );
    }

    @Test
    void adjustRoundTimer_blankReason_acceptedAndOmittedFromAudit() {
        UUID roundId = UUID.randomUUID();
        Instant originalDeadline = Instant.now().plusSeconds(3600);
        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setDeadlineAt(originalDeadline);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        roundService.adjustRoundTimer(roundId, 300, "  ", adminUser);

        verify(auditLogService).recordAdminEvent(
                eq(adminUser), eq("ROUND_TIMER_ADJUSTED"), eq("ROUND"), eq(roundId), argThat(details ->
                        !details.containsKey("reason"))
        );
    }

    @Test
    void adjustRoundTimer_auditActorIsAdmin() {
        UUID roundId = UUID.randomUUID();
        Instant originalDeadline = Instant.now().plusSeconds(3600);
        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setDeadlineAt(originalDeadline);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        RoundTimerAdjustmentResponse result = roundService.adjustRoundTimer(
                roundId, 300, "approved", adminUser);

        assertThat(result.newDeadlineAt()).isEqualTo(originalDeadline.plusSeconds(300));
        verify(auditLogService).recordAdminEvent(
                eq(adminUser), eq("ROUND_TIMER_ADJUSTED"), eq("ROUND"), eq(roundId), argThat(details ->
                        details.get("reason").equals("approved")
                                && details.get("adjusted_at") != null)
        );
    }

    @Test
    void adjustRoundTimer_invalidRoundState_throwsConflictNot500() {
        UUID roundId = UUID.randomUUID();
        Round round = roundWith(roundId, RoundStatus.READY);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.adjustRoundTimer(roundId, 30, "approved", adminUser));

        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.code()).isEqualTo("INVALID_STATE_TRANSITION");
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void adjustRoundTimer_competitionCancelled_throwsInvalidStateTransition() {
        UUID roundId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.CANCELLED);

        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setCompetition(competition);
        round.setDeadlineAt(Instant.now().plusSeconds(3600));

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.adjustRoundTimer(roundId, 30, "approved", adminUser));

        assertThat(ex.getMessage()).contains("CANCELLED");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
        verify(auditLogService, never()).recordAdminEvent(any(), anyString(), anyString(), any(), anyMap());
    }

    @Test
    void adjustRoundTimer_competitionCompleted_throwsInvalidStateTransition() {
        UUID roundId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.COMPLETED);

        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setCompetition(competition);
        round.setDeadlineAt(Instant.now().plusSeconds(3600));

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.adjustRoundTimer(roundId, 30, "approved", adminUser));

        assertThat(ex.getMessage()).contains("COMPLETED");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
        verify(auditLogService, never()).recordAdminEvent(any(), anyString(), anyString(), any(), anyMap());
    }

    @Test
    void adjustRoundTimer_competitionArchived_throwsInvalidStateTransition() {
        UUID roundId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ARCHIVED);

        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setCompetition(competition);
        round.setDeadlineAt(Instant.now().plusSeconds(3600));

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.adjustRoundTimer(roundId, 30, "approved", adminUser));

        assertThat(ex.getMessage()).contains("ARCHIVED");
        assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
        verify(roundRepository, never()).save(any());
        verify(auditLogService, never()).recordAdminEvent(any(), anyString(), anyString(), any(), anyMap());
    }

    // ==================== pauseRound tests ====================

    @Test
    void pauseRound_expiredActiveRound_clampsRemainingTimeToZero() {
        UUID roundId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setCompetition(competition);
        round.setDeadlineAt(Instant.now().minusSeconds(1));
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        Round result = roundService.pauseRound(roundId, adminUser);

        assertThat(result.getRemainingSecondsAtPause()).isZero();
    }

    @Test
    void pauseRound_activeRound_pausesCompetitionAndRecordsAudit() {
        UUID roundId = UUID.randomUUID();

        Competition competition = mock(Competition.class);
        Round round = roundWith(roundId, RoundStatus.ACTIVE);
        round.setCompetition(competition);
        round.setStartedAt(Instant.now());
        round.setDeadlineAt(Instant.now().plusSeconds(3600));
        round.setRemainingSecondsAtPause(null);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        Round result = roundService.pauseRound(roundId, adminUser);

        assertThat(result).isSameAs(round);
        assertThat(result.getStatus()).isEqualTo(RoundStatus.PAUSED);
        assertThat(result.getPausedAt()).isNotNull();
        assertThat(result.getRemainingSecondsAtPause()).isBetween(3590, 3600);
        verify(roundRepository).save(round);
        verify(competition).setGlobalPaused(true);
        verify(competitionRepository).save(competition);
        verify(superOverService).pauseForGlobalCompetition(any(), any());
        verify(auditLogService).recordAdminEvent(
                eq(adminUser), eq("GLOBAL_PAUSE_EXECUTED"), eq("ROUND"), eq(roundId), argThat(details ->
                        roundId.toString().equals(details.get("round_id"))
                                && details.get("paused_at") != null
                                && details.get("remaining_seconds") != null
                                && details.get("previous_deadline_at") != null
                                && !details.containsKey("reason")
                                && !details.containsKey("event_lead_authorized_by")
                                && !details.containsKey("event_lead_authorization_reference"))
        );
    }

    @Test
    void pauseRound_alreadyPaused_rejectedWithoutChangingPreservedRemainingTime() {
        UUID roundId = UUID.randomUUID();
        Instant pausedAt = Instant.now().minusSeconds(60);

        Round round = roundWith(roundId, RoundStatus.PAUSED);
        round.setPausedAt(pausedAt);
        round.setRemainingSecondsAtPause(120);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        assertThrows(InvalidStateTransitionException.class, () -> roundService.pauseRound(roundId, adminUser));

        assertThat(round.getStatus()).isEqualTo(RoundStatus.PAUSED);
        assertThat(round.getPausedAt()).isEqualTo(pausedAt);
        assertThat(round.getRemainingSecondsAtPause()).isEqualTo(120);
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(competitionRepository, auditLogService);
    }

    // ==================== resumeRound tests ====================

    @Test
    void resumeRound_zeroRemaining_resumesWithImmediateSharedDeadline() {
        UUID roundId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        Round round = roundWith(roundId, RoundStatus.PAUSED);
        round.setCompetition(competition);
        round.setPausedAt(Instant.now().minusSeconds(30));
        round.setRemainingSecondsAtPause(0);
        round.setDeadlineAt(Instant.now().minusSeconds(60));
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        Instant before = Instant.now();
        Round result = roundService.resumeRound(roundId, adminUser);
        Instant after = Instant.now();

        assertThat(result.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        assertThat(result.getDeadlineAt()).isBetween(before, after);
        assertThat(result.getRemainingSecondsAtPause()).isNull();
        verify(competition).setGlobalPaused(false);
        verify(superOverService).resumeForGlobalCompetition(any(), any());
    }

    @Test
    void resumeRound_pausedRound_resumesWithRemainingTimeAndClearsCompetitionPause() {
        UUID roundId = UUID.randomUUID();

        Competition competition = mock(Competition.class);
        Round round = roundWith(roundId, RoundStatus.PAUSED);
        round.setCompetition(competition);
        round.setPausedAt(Instant.now().minusSeconds(30));
        round.setRemainingSecondsAtPause(300);
        round.setDeadlineAt(Instant.now().minusSeconds(60));

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));
        stubActiveAdmin();

        Instant before = Instant.now();
        Round result = roundService.resumeRound(roundId, adminUser);
        Instant after = Instant.now();

        assertThat(result).isSameAs(round);
        assertThat(result.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        assertThat(result.getPausedAt()).isNull();
        assertThat(result.getRemainingSecondsAtPause()).isNull();
        assertThat(result.getDeadlineAt()).isBetween(
                before.plusSeconds(300), after.plusSeconds(300));
        verify(roundRepository).save(round);
        verify(competition).setGlobalPaused(false);
        verify(competitionRepository).save(competition);
        verify(auditLogService).recordAdminEvent(
                eq(adminUser), eq("GLOBAL_RESUME_EXECUTED"), eq("ROUND"), eq(roundId), argThat(details ->
                        !details.containsKey("reason")
                                && roundId.toString().equals(details.get("round_id"))
                                && details.get("resumed_at") != null
                                && details.get("remaining_seconds") != null
                                && details.get("new_deadline_at") != null
                                && !details.containsKey("event_lead_authorized_by")
                                && !details.containsKey("event_lead_authorization_reference"))
        );
    }

    @Test
    void resumeRound_nonPausedRound_throws() {
        UUID roundId = UUID.randomUUID();

        Round round = roundWith(roundId, RoundStatus.ACTIVE);

        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubActiveAdmin();

        InvalidStateTransitionException ex = assertThrows(InvalidStateTransitionException.class,
                () -> roundService.resumeRound(roundId, adminUser));

        assertThat(ex.getMessage()).contains("round is not paused");
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(competitionRepository, auditLogService);
    }

    // ==================== closeExpiredRounds tests ====================

    @Test
    void closeExpiredRounds_activePastDeadline_autoPublishesWithSystemAudit() {
        UUID roundId = UUID.randomUUID();

        Round expiredRound = roundWith(roundId, RoundStatus.ACTIVE);
        expiredRound.setClosedAt(null);
        expiredRound.setDeadlineAt(Instant.now().minusSeconds(60));

        when(roundRepository.findByStatusAndDeadlineAtLessThanEqual(
                eq(RoundStatus.ACTIVE), any())).thenReturn(List.of(expiredRound));
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(expiredRound));
        when(roundRepository.save(any(Round.class))).thenAnswer(invocation -> invocation.getArgument(0));

        roundService.closeExpiredRounds();

        // Approved automatic-finalization lifecycle: scheduled close (ROUND_CLOSED +
        // closed_at) -> read-only reconciliation -> RESULTS_PENDING -> automatic
        // publication to RESULTS_PUBLISHED with resultsVerifiedAt and
        // resultsPublishedAt persisted; SYSTEM audits only, no admin actor.
        assertThat(expiredRound.getClosedAt()).isNotNull();
        assertThat(expiredRound.getStatus()).isEqualTo(RoundStatus.RESULTS_PUBLISHED);
        assertThat(expiredRound.getResultsVerifiedAt()).isNotNull();
        assertThat(expiredRound.getResultsPublishedAt()).isNotNull();
        verify(roundRepository).acquireRoundWriteLock();
        verify(roundRepository, times(2)).findByIdForUpdate(roundId);
        // read-only reconciliation against immutable score events + accepted submissions
        // (run once at close and again in automatic finalization)
        verify(roundScoreRepository, times(2)).findByRoundIdOrderByTotalPointsDesc(roundId);
        verify(scoreEventRepository, times(2)).findByRoundId(roundId);
        verify(submissionRepository, times(2)).findByRoundId(roundId);
        verify(roundRepository, times(3)).save(expiredRound);
        // system audit mechanism; never recordAdminEvent with a null actor
        verify(auditLogService).recordSystemEvent(eq("ROUND_CLOSED"), eq("ROUND"), eq(roundId), argThat(anyMapWithSize(1)));
        verify(auditLogService).recordSystemEvent(eq("RESULTS_PENDING"), eq("ROUND"), eq(roundId), argThat(anyMapWithSize(1)));
        verify(auditLogService).recordSystemEvent(eq("RESULTS_AUTO_PUBLISHED"), eq("ROUND"), eq(roundId), argThat(anyMapWithSize(3)));
        verify(auditLogService, never()).recordAdminEvent(any(), anyString(), anyString(), any(), anyMap());
    }

    @Test
    void closeExpiredRounds_competitionPaused_doesNotCloseOrReconcile() {
        UUID roundId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getGlobalPaused()).thenReturn(true);
        Round expiredRound = roundWith(roundId, RoundStatus.ACTIVE);
        expiredRound.setCompetition(competition);
        expiredRound.setDeadlineAt(Instant.now().minusSeconds(60));

        when(roundRepository.findByStatusAndDeadlineAtLessThanEqual(
                eq(RoundStatus.ACTIVE), any())).thenReturn(List.of(expiredRound));
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(expiredRound));

        roundService.closeExpiredRounds();

        verify(roundRepository, never()).save(any());
        verifyNoInteractions(scoreEventRepository, submissionRepository, auditLogService);
        verify(roundScoreRepository, never()).findByRoundIdOrderByTotalPointsDesc(any());
    }

    @Test
    void closeExpiredRounds_noRoundsToClose_doesNothing() {
        when(roundRepository.findByStatusAndDeadlineAtLessThanEqual(
                eq(RoundStatus.ACTIVE), any())).thenReturn(Collections.emptyList());

        roundService.closeExpiredRounds();

        verify(roundRepository, never()).save(any());
    }

    private static ArgumentMatcher<Map<String, Object>> anyMapWithSize(int size) {
        return map -> map != null && map.size() == size;
    }


}
