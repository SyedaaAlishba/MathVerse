package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.qualification.QualificationService;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionService;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundService;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.scoring.ScoreEventRepository;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.superover.TieBreakParticipantRepository;
import com.mathverse.superover.SuperOverService;
import com.mathverse.superover.TieBreakQuestionRepository;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Focused unit tests for results verification (RESULTS_PENDING -> RESULTS_VERIFIED)
 * and publication (RESULTS_VERIFIED -> RESULTS_PUBLISHED) on {@link RoundService}.
 */
@ExtendWith(MockitoExtension.class)
class RoundResultsServiceTest {

    @Mock private RoundRepository roundRepository;
    @Mock private CompetitionRepository competitionRepository;
    @Mock private QuestionRepository questionRepository;
    @Mock private QuestionOptionRepository questionOptionRepository;
    @Mock private QuestionService questionService;
    @Mock private AdminUserRepository adminUserRepository;
    @Mock private AuditLogService auditLogService;
    @Mock private TeamRepository teamRepository;
    @Mock private ScoreEventRepository scoreEventRepository;
    @Mock private RoundScoreRepository roundScoreRepository;
    @Mock private SubmissionRepository submissionRepository;
    @Mock private QualificationRepository qualificationRepository;
    @Mock private QualificationService qualificationService;
    @Mock private RoundParticipationRepository roundParticipationRepository;
    @Mock private TieBreakRepository tieBreakRepository;
    @Mock private TieBreakQuestionRepository tieBreakQuestionRepository;
    @Mock private TieBreakParticipantRepository tieBreakParticipantRepository;
    @Mock private SuperOverService superOverService;

    private RoundService roundService;

    private UUID roundId;
    private UUID competitionId;
    private UUID adminId;
    private AdminUser admin;
    private Competition competition;

    @BeforeEach
    void setUp() {
        roundService = new RoundService(
                roundRepository, competitionRepository, questionRepository, questionOptionRepository,
                questionService, adminUserRepository, auditLogService, teamRepository, scoreEventRepository,
                roundScoreRepository, submissionRepository, qualificationRepository, qualificationService,
                roundParticipationRepository,
                tieBreakRepository, tieBreakQuestionRepository, tieBreakParticipantRepository, superOverService);
        roundId = UUID.randomUUID();
        competitionId = UUID.randomUUID();
        adminId = UUID.randomUUID();
        admin = activeAdmin(adminId);
        competition = newEntity(Competition.class);
        competition.setStatus(CompetitionStatus.ACTIVE);
        ReflectionTestUtils.setField(competition, "id", competitionId);
    }

    // ============================== verification ==============================

    @Test
    void verifyResults_resultsPending_transitionsToVerified_persistsActorAndTimestamp_andFinalizesQualification() {
        Round round = round(roundId, RoundStatus.RESULTS_PENDING, 1);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubEmptyReconciliation(roundId);
        when(qualificationService.qualifyRound(roundId, admin)).thenReturn(List.of());
        when(roundRepository.save(any(Round.class))).thenAnswer(inv -> inv.getArgument(0));

        Round result = roundService.verifyResults(roundId, admin);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.RESULTS_VERIFIED);
        assertThat(result.getResultsVerifiedAt()).isNotNull();
        assertThat(result.getResultsVerifiedBy()).isSameAs(admin);
        verify(roundRepository).acquireRoundWriteLock();
        verify(qualificationService).qualifyRound(roundId, admin);
        verify(roundRepository).save(round);
        verify(auditLogService).recordAdminEvent(
                eq(admin), eq("RESULTS_VERIFIED"), eq("ROUND"), eq(roundId), anyMap());
    }

    @Test
    void verifyResults_round4_skipsQualificationButStillVerifies() {
        Round round = round(roundId, RoundStatus.RESULTS_PENDING, 4);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubEmptyReconciliation(roundId);
        when(roundRepository.save(any(Round.class))).thenAnswer(inv -> inv.getArgument(0));

        Round result = roundService.verifyResults(roundId, admin);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.RESULTS_VERIFIED);
        verify(qualificationService, never()).qualifyRound(any(UUID.class), any(AdminUser.class));
        verify(auditLogService).recordAdminEvent(
                eq(admin), eq("RESULTS_VERIFIED"), eq("ROUND"), eq(roundId), anyMap());
    }

    @Test
    void verifyResults_invalidTransition_whenNotResultsPending_throws() {
        for (RoundStatus bad : new RoundStatus[]{RoundStatus.READY, RoundStatus.ACTIVE, RoundStatus.PAUSED,
                RoundStatus.ROUND_CLOSED, RoundStatus.RESULTS_PUBLISHED}) {
            Round round = round(roundId, bad, 1);
            when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));

            assertThrows(InvalidStateTransitionException.class,
                    () -> roundService.verifyResults(roundId, admin), "status " + bad);
        }
        verify(roundRepository, never()).save(any());
        verify(qualificationService, never()).qualifyRound(any(UUID.class), any(AdminUser.class));
        verifyNoInteractions(auditLogService);
    }

    @Test
    void verifyResults_alreadyVerified_idempotentNoOp_noDuplicateSideEffects() {
        Round round = round(roundId, RoundStatus.RESULTS_VERIFIED, 1);
        round.setResultsVerifiedAt(Instant.now());
        round.setResultsVerifiedBy(admin);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));

        Round result = roundService.verifyResults(roundId, admin);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.RESULTS_VERIFIED);
        verify(roundRepository, never()).save(any());
        verify(qualificationService, never()).qualifyRound(any(UUID.class), any(AdminUser.class));
        verifyNoInteractions(auditLogService);
        // reconciliation not re-run on idempotent retry
        verify(roundScoreRepository, never()).findByRoundIdOrderByTotalPointsDesc(any(UUID.class));
    }

    @Test
    void verifyResults_blocksOnScoreDiscrepancy_atomicNothingWritten() {
        Round round = round(roundId, RoundStatus.RESULTS_PENDING, 1);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        // aggregate says 100 points but no immutable score event exists -> discrepancy
        RoundScore score = org.mockito.Mockito.mock(RoundScore.class);
        Team team = org.mockito.Mockito.mock(Team.class);
        when(team.getId()).thenReturn(UUID.randomUUID());
        when(score.getTeam()).thenReturn(team);
        when(score.getTotalPoints()).thenReturn(100);
        when(score.getCorrectAnswers()).thenReturn(0);
        when(score.getSubmittedAnswers()).thenReturn(0);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(roundId)).thenReturn(List.of(score));
        when(scoreEventRepository.findByRoundId(roundId)).thenReturn(List.of());
        when(submissionRepository.findByRoundId(roundId)).thenReturn(List.of());

        assertThrows(InvalidStateTransitionException.class, () -> roundService.verifyResults(roundId, admin));

        assertThat(round.getStatus()).isEqualTo(RoundStatus.RESULTS_PENDING);
        verify(roundRepository, never()).save(any());
        verify(qualificationService, never()).qualifyRound(any(UUID.class), any(AdminUser.class));
        verifyNoInteractions(auditLogService);
    }

    @Test
    void verifyResults_qualificationFailure_propagates_nothingCommitted() {
        Round round = round(roundId, RoundStatus.RESULTS_PENDING, 1);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        stubEmptyReconciliation(roundId);
        when(qualificationService.qualifyRound(roundId, admin))
                .thenThrow(new InvalidStateTransitionException("qualification boom"));

        assertThrows(InvalidStateTransitionException.class, () -> roundService.verifyResults(roundId, admin));

        assertThat(round.getStatus()).isEqualTo(RoundStatus.RESULTS_PENDING);
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    // ============================== publication ==============================

    @Test
    void publishResults_resultsVerified_transitionsToPublished_persistsActorAndTimestamp_doesNotRecalculate() {
        Round round = round(roundId, RoundStatus.RESULTS_VERIFIED, 1);
        round.setResultsVerifiedAt(Instant.now());
        round.setResultsVerifiedBy(admin);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));
        when(roundRepository.save(any(Round.class))).thenAnswer(inv -> inv.getArgument(0));

        Round result = roundService.publishResults(roundId, admin);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.RESULTS_PUBLISHED);
        assertThat(result.getResultsPublishedAt()).isNotNull();
        assertThat(result.getResultsPublishedBy()).isSameAs(admin);
        // publication does not recalculate qualification or scores
        verify(qualificationService, never()).qualifyRound(any(UUID.class), any(AdminUser.class));
        verify(roundRepository).save(round);
        verify(auditLogService).recordAdminEvent(
                eq(admin), eq("RESULTS_PUBLISHED"), eq("ROUND"), eq(roundId), anyMap());
    }

    @Test
    void publishResults_invalidTransition_whenNotVerified_throws() {
        for (RoundStatus bad : new RoundStatus[]{RoundStatus.READY, RoundStatus.ACTIVE, RoundStatus.ROUND_CLOSED,
                RoundStatus.RESULTS_PENDING}) {
            Round round = round(roundId, bad, 1);
            when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));

            assertThrows(InvalidStateTransitionException.class,
                    () -> roundService.publishResults(roundId, admin), "status " + bad);
        }
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void publishResults_verifiedButMissingVerificationPersistence_throws() {
        Round round = round(roundId, RoundStatus.RESULTS_VERIFIED, 1); // no verified_at / verified_by
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));

        assertThrows(InvalidStateTransitionException.class, () -> roundService.publishResults(roundId, admin));
        verify(roundRepository, never()).save(any());
    }

    @Test
    void publishResults_alreadyPublished_idempotentNoOp() {
        Round round = round(roundId, RoundStatus.RESULTS_PUBLISHED, 1);
        round.setResultsVerifiedAt(Instant.now());
        round.setResultsVerifiedBy(admin);
        round.setResultsPublishedAt(Instant.now());
        round.setResultsPublishedBy(admin);
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));

        Round result = roundService.publishResults(roundId, admin);

        assertThat(result.getStatus()).isEqualTo(RoundStatus.RESULTS_PUBLISHED);
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    // ============================== authorization ==============================

    @Test
    void verifyResults_inactiveAdmin_forbidden() {
        AdminUser inactive = activeAdmin(adminId);
        inactive.setStatus(AdminUserStatus.INACTIVE);

        assertThrows(ForbiddenOperationException.class, () -> roundService.verifyResults(roundId, inactive));
        verifyNoInteractions(roundRepository, qualificationService, auditLogService);
    }

    @Test
    void verifyResults_lockedAdmin_forbidden() {
        AdminUser locked = activeAdmin(adminId);
        locked.setStatus(AdminUserStatus.LOCKED);

        assertThrows(ForbiddenOperationException.class, () -> roundService.verifyResults(roundId, locked));
        verifyNoInteractions(roundRepository, qualificationService, auditLogService);
    }

    @Test
    void verifyResults_nullAdmin_forbidden() {
        assertThrows(ForbiddenOperationException.class, () -> roundService.verifyResults(roundId, null));
        verifyNoInteractions(roundRepository, qualificationService, auditLogService);
    }

    @Test
    void publishResults_inactiveAdmin_forbidden() {
        AdminUser inactive = activeAdmin(adminId);
        inactive.setStatus(AdminUserStatus.INACTIVE);

        assertThrows(ForbiddenOperationException.class, () -> roundService.publishResults(roundId, inactive));
        verifyNoInteractions(roundRepository, qualificationService, auditLogService);
    }

    @Test
    void publishResults_nullAdmin_forbidden() {
        assertThrows(ForbiddenOperationException.class, () -> roundService.publishResults(roundId, null));
        verifyNoInteractions(roundRepository, qualificationService, auditLogService);
    }

    // ============================== round progression ==============================

    @Test
    void startRound_nextRound_blockedUntilPreviousResultsPublished() {
        UUID round2Id = UUID.randomUUID();
        Round round2 = round(round2Id, RoundStatus.READY, 2);
        round2.setCompetition(competition);
        round2.setDurationSeconds(1500);
        Round prev = round(roundId, RoundStatus.RESULTS_VERIFIED, 1); // verified but NOT published
        prev.setCompetition(competition);
        when(roundRepository.findByIdForUpdate(round2Id)).thenReturn(Optional.of(round2));
        when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 1))
                .thenReturn(Optional.of(prev));

        assertThrows(InvalidStateTransitionException.class, () -> roundService.startRound(round2Id, admin));
        verify(roundRepository, never()).save(any());
    }

    // ============================== helpers ==============================

    private void stubEmptyReconciliation(UUID id) {
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(id)).thenReturn(List.of());
        when(scoreEventRepository.findByRoundId(id)).thenReturn(List.of());
        when(submissionRepository.findByRoundId(id)).thenReturn(List.of());
    }

    private Round round(UUID id, RoundStatus status, int roundNumber) {
        Round round = newEntity(Round.class);
        ReflectionTestUtils.setField(round, "id", id);
        round.setStatus(status);
        round.setRoundNumber((short) roundNumber);
        round.setCompetition(competition);
        round.setClosedAt(Instant.now());
        round.setDurationSeconds(600);
        return round;
    }

    private static AdminUser activeAdmin(UUID id) {
        AdminUser admin = newEntity(AdminUser.class);
        ReflectionTestUtils.setField(admin, "id", id);
        admin.setStatus(AdminUserStatus.ACTIVE);
        return admin;
    }

    private static <T> T newEntity(Class<T> type) {
        try {
            var ctor = type.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
