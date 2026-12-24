package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Focused unit tests for the results lifecycle on {@link RoundService}:
 * scheduled close -&gt; reconciliation -&gt; {@code RESULTS_PENDING} (DDD §11.5/§13.1),
 * system audit, rollback (no partial state on reconciliation failure), invalid transitions,
 * and the full close -&gt; verify -&gt; publish chain on the real produced state.
 */
@ExtendWith(MockitoExtension.class)
class ResultsLifecycleTest {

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
    private AdminUser admin;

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
        admin = newEntity(AdminUser.class);
        ReflectionTestUtils.setField(admin, "id", UUID.randomUUID());
        admin.setStatus(AdminUserStatus.ACTIVE);
    }

    // ==================== scheduled close -> reconciliation -> RESULTS_PENDING ====================

    @Test
    void closeExpiredRounds_expiredActive_locksReconciles_closesToResultsPending_systemAudit() {
        Round round = expiredActiveRound(roundId, 1);
        stubExpiredScan(round);
        stubRelock(round);
        stubEmptyReconciliation(roundId);
        when(roundRepository.save(any(Round.class))).thenAnswer(inv -> inv.getArgument(0));

        roundService.closeExpiredRounds();

        // Approved automatic-finalization lifecycle: close → reconciliation → automatic
        // publication to RESULTS_PUBLISHED in one transaction (no manual verify/publish).
        assertThat(round.getClosedAt()).isNotNull();
        assertThat(round.getStatus()).isEqualTo(RoundStatus.RESULTS_PUBLISHED);
        assertThat(round.getResultsVerifiedAt()).isNotNull();
        assertThat(round.getResultsPublishedAt()).isNotNull();
        // locking preserved
        verify(roundRepository, times(2)).findByIdForUpdate(roundId);
        // read-only reconciliation against immutable score events + accepted submissions
        verify(roundScoreRepository, times(2)).findByRoundIdOrderByTotalPointsDesc(roundId);
        verify(scoreEventRepository, times(2)).findByRoundId(roundId);
        verify(submissionRepository, times(2)).findByRoundId(roundId);
        verify(roundRepository, times(3)).save(round);
        // system-audit mechanism only; never recordAdminEvent with a null actor
        verify(auditLogService).recordSystemEvent(eq("ROUND_CLOSED"), eq("ROUND"), eq(roundId), anyMap());
        verify(auditLogService).recordSystemEvent(eq("RESULTS_PENDING"), eq("ROUND"), eq(roundId), anyMap());
        verify(auditLogService).recordSystemEvent(eq("RESULTS_AUTO_PUBLISHED"), eq("ROUND"), eq(roundId), anyMap());
        verify(auditLogService, never()).recordAdminEvent(any(), anyString(), anyString(), any(), anyMap());
    }

    @Test
    void closeExpiredRounds_balancedScoreEventsAndSubmissions_reconcilesAndCloses() {
        Round round = expiredActiveRound(roundId, 1);
        UUID teamId = UUID.randomUUID();
        stubExpiredScan(round);
        stubRelock(round);
        // round_scores aggregate matches one correct score event + one accepted submission
        RoundScore score = newEntity(RoundScore.class);
        score.setTeam(teamWithId(teamId));
        score.setTotalPoints(100);
        score.setCorrectAnswers(1);
        score.setSubmittedAnswers(1);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(roundId)).thenReturn(List.of(score));
        when(scoreEventRepository.findByRoundId(roundId))
                .thenReturn(List.of(scoreEvent(teamId, 100)));
        when(submissionRepository.findByRoundId(roundId))
                .thenReturn(List.of(submission(teamId)));
        when(roundRepository.save(any(Round.class))).thenAnswer(inv -> inv.getArgument(0));

        roundService.closeExpiredRounds();

        // Approved automatic-finalization lifecycle: automatic publication to RESULTS_PUBLISHED.
        assertThat(round.getStatus()).isEqualTo(RoundStatus.RESULTS_PUBLISHED);
        assertThat(round.getClosedAt()).isNotNull();
        assertThat(round.getResultsVerifiedAt()).isNotNull();
        assertThat(round.getResultsPublishedAt()).isNotNull();
        verify(auditLogService).recordSystemEvent(eq("ROUND_CLOSED"), eq("ROUND"), eq(roundId), anyMap());
        verify(auditLogService).recordSystemEvent(eq("RESULTS_PENDING"), eq("ROUND"), eq(roundId), anyMap());
        verify(auditLogService).recordSystemEvent(eq("RESULTS_AUTO_PUBLISHED"), eq("ROUND"), eq(roundId), anyMap());
        verify(auditLogService, never()).recordAdminEvent(any(), anyString(), anyString(), any(), anyMap());
    }

    // ==================== reconciliation failure -> rollback ====================

    @Test
    void closeExpiredRounds_reconciliationDiscrepancy_rollsBack_noStatusChange_noSave_noAudit() {
        Round round = expiredActiveRound(roundId, 1);
        stubExpiredScan(round);
        stubRelock(round);
        // round_scores claims 100 points but there is no immutable score event -> discrepancy
        RoundScore score = newEntity(RoundScore.class);
        score.setTeam(teamWithId(UUID.randomUUID()));
        score.setTotalPoints(100);
        score.setCorrectAnswers(0);
        score.setSubmittedAnswers(0);
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(roundId)).thenReturn(List.of(score));
        when(scoreEventRepository.findByRoundId(roundId)).thenReturn(List.of());
        when(submissionRepository.findByRoundId(roundId)).thenReturn(List.of());

        assertThrows(InvalidStateTransitionException.class, () -> roundService.closeExpiredRounds());

        // nothing applied: round unchanged in-memory, nothing persisted, no audit (transaction rolls back)
        assertThat(round.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        assertThat(round.getClosedAt()).isNull();
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void closeExpiredRounds_submissionWithoutAggregate_rollsBack_noAudit() {
        Round round = expiredActiveRound(roundId, 1);
        UUID teamId = UUID.randomUUID();
        stubExpiredScan(round);
        stubRelock(round);
        // accepted submission exists but no round_scores aggregate row
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(roundId)).thenReturn(List.of());
        when(scoreEventRepository.findByRoundId(roundId)).thenReturn(List.of());
        when(submissionRepository.findByRoundId(roundId)).thenReturn(List.of(submission(teamId)));

        assertThrows(InvalidStateTransitionException.class, () -> roundService.closeExpiredRounds());

        assertThat(round.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    // ==================== invalid transitions / pause protection ====================

    @Test
    void closeExpiredRounds_noRounds_doesNothing() {
        when(roundRepository.findByStatusAndDeadlineAtLessThanEqual(eq(RoundStatus.ACTIVE), any()))
                .thenReturn(List.of());

        roundService.closeExpiredRounds();

        // The write lock is always acquired first (lifecycle safety), even when no
        // round needs closing; nothing is saved or audited in this case.
        verify(roundRepository).acquireRoundWriteLock();
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void closeExpiredRounds_roundNoLongerExpiredUnderLock_skipped() {
        Round scanned = expiredActiveRound(roundId, 1);
        stubExpiredScan(scanned);
        // under the lock the round was concurrently adjusted to a future deadline
        Round refreshed = expiredActiveRound(roundId, 1);
        refreshed.setDeadlineAt(Instant.now().plusSeconds(3600));
        stubRelock(refreshed);

        roundService.closeExpiredRounds();

        assertThat(refreshed.getStatus()).isEqualTo(RoundStatus.ACTIVE);
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void closeExpiredRounds_roundNotActiveUnderLock_skipped() {
        Round scanned = expiredActiveRound(roundId, 1);
        stubExpiredScan(scanned);
        // under the lock the round already left ACTIVE (e.g. paused or already closed)
        for (RoundStatus bad : new RoundStatus[]{RoundStatus.PAUSED, RoundStatus.READY,
                RoundStatus.ROUND_CLOSED, RoundStatus.RESULTS_PENDING, RoundStatus.RESULTS_VERIFIED,
                RoundStatus.RESULTS_PUBLISHED}) {
            Round refreshed = expiredActiveRound(roundId, 1);
            refreshed.setStatus(bad);
            when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(refreshed));

            roundService.closeExpiredRounds();
        }

        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    @Test
    void closeExpiredRounds_pausedRoundIsNeverClosed() {
        // PRD §12.4: a round must not close while a global pause is active; the scan only matches ACTIVE
        Round paused = expiredActiveRound(roundId, 1);
        paused.setStatus(RoundStatus.PAUSED);
        paused.setPausedAt(Instant.now());
        paused.setRemainingSecondsAtPause(60);
        when(roundRepository.findByStatusAndDeadlineAtLessThanEqual(eq(RoundStatus.ACTIVE), any()))
                .thenReturn(List.of()); // paused rounds are not returned for the ACTIVE scan

        roundService.closeExpiredRounds();

        assertThat(paused.getStatus()).isEqualTo(RoundStatus.PAUSED);
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    // ==================== complete lifecycle: close -> verify -> publish ====================

    @Test
    void completeLifecycle_closeAutoPublishes_thenManualVerifyPublishGuards() {
        Round round = expiredActiveRound(roundId, 1);
        stubExpiredScan(round);
        stubRelock(round);
        stubEmptyReconciliation(roundId);
        when(roundRepository.save(any(Round.class))).thenAnswer(inv -> inv.getArgument(0));

        // invalid: cannot verify/publish before the round has been closed
        round.setStatus(RoundStatus.ACTIVE);
        assertThrows(InvalidStateTransitionException.class, () -> roundService.verifyResults(roundId, admin));
        assertThrows(InvalidStateTransitionException.class, () -> roundService.publishResults(roundId, admin));

        // 1. scheduled close -> automatic publication to RESULTS_PUBLISHED (single automatic flow)
        round.setStatus(RoundStatus.ACTIVE);
        roundService.closeExpiredRounds();
        assertThat(round.getStatus()).isEqualTo(RoundStatus.RESULTS_PUBLISHED);
        assertThat(round.getClosedAt()).isNotNull();
        assertThat(round.getResultsVerifiedAt()).isNotNull();
        assertThat(round.getResultsPublishedAt()).isNotNull();
        // qualification is finalized automatically for round 1 (SYSTEM; no admin actor)
        verify(qualificationService).qualifyRoundAutomatically(roundId);
        // system audits only; no manual admin verify/publish events
        verify(auditLogService).recordSystemEvent(eq("ROUND_CLOSED"), eq("ROUND"), eq(roundId), anyMap());
        verify(auditLogService).recordSystemEvent(eq("RESULTS_PENDING"), eq("ROUND"), eq(roundId), anyMap());
        verify(auditLogService).recordSystemEvent(eq("RESULTS_AUTO_PUBLISHED"), eq("ROUND"), eq(roundId), anyMap());
        verify(auditLogService, never()).recordAdminEvent(any(), anyString(), anyString(), any(), anyMap());

        // After automatic publication the manual service operations are guarded:
        // verification requires RESULTS_PENDING, which the automatic flow skips.
        assertThrows(InvalidStateTransitionException.class, () -> roundService.verifyResults(roundId, admin));
        // publication on an already-published round is an idempotent no-op
        Round published = roundService.publishResults(roundId, admin);
        assertThat(published.getStatus()).isEqualTo(RoundStatus.RESULTS_PUBLISHED);

        // invalid transitions out of the terminal state
        assertThrows(InvalidStateTransitionException.class, () -> roundService.verifyResults(roundId, admin));
    }

    @Test
    void verifyResults_roundClosedButNotPending_invalidTransition() {
        // ROUND_CLOSED alone is not enough; reconciliation + RESULTS_PENDING must have completed
        Round round = expiredActiveRound(roundId, 1);
        round.setStatus(RoundStatus.ROUND_CLOSED);
        round.setClosedAt(Instant.now());
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));

        assertThrows(InvalidStateTransitionException.class, () -> roundService.verifyResults(roundId, admin));
        verifyNoInteractions(auditLogService);
    }

    @Test
    void publishResults_requiresVerifiedNotMerelyClosed_invalidTransition() {
        Round round = expiredActiveRound(roundId, 1);
        round.setStatus(RoundStatus.ROUND_CLOSED);
        round.setClosedAt(Instant.now());
        when(roundRepository.findByIdForUpdate(roundId)).thenReturn(Optional.of(round));

        assertThrows(InvalidStateTransitionException.class, () -> roundService.publishResults(roundId, admin));
        verify(roundRepository, never()).save(any());
        verifyNoInteractions(auditLogService);
    }

    // ==================== helpers ====================

    private void stubExpiredScan(Round round) {
        when(roundRepository.findByStatusAndDeadlineAtLessThanEqual(eq(RoundStatus.ACTIVE), any()))
                .thenReturn(List.of(round));
    }

    private void stubRelock(Round round) {
        when(roundRepository.findByIdForUpdate(round.getId())).thenReturn(Optional.of(round));
    }

    private void stubEmptyReconciliation(UUID id) {
        when(roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(id)).thenReturn(List.of());
        when(scoreEventRepository.findByRoundId(id)).thenReturn(List.of());
        when(submissionRepository.findByRoundId(id)).thenReturn(List.of());
    }

    private Round expiredActiveRound(UUID id, int roundNumber) {
        Round round = newEntity(Round.class);
        ReflectionTestUtils.setField(round, "id", id);
        round.setStatus(RoundStatus.ACTIVE);
        round.setRoundNumber((short) roundNumber);
        round.setDurationSeconds(600);
        round.setStartedAt(Instant.now().minusSeconds(700));
        round.setDeadlineAt(Instant.now().minusSeconds(60));
        round.setClosedAt(null);
        Competition competition = newEntity(Competition.class);
        ReflectionTestUtils.setField(competition, "id", competitionId);
        round.setCompetition(competition);
        return round;
    }

    private static Team teamWithId(UUID id) {
        Team team = newEntity(Team.class);
        ReflectionTestUtils.setField(team, "id", id);
        return team;
    }

    private static com.mathverse.scoring.ScoreEvent scoreEvent(UUID teamId, int points) {
        com.mathverse.scoring.ScoreEvent event = newEntity(com.mathverse.scoring.ScoreEvent.class);
        ReflectionTestUtils.setField(event, "team", teamWithId(teamId));
        ReflectionTestUtils.setField(event, "pointsAwarded", points);
        return event;
    }

    private static com.mathverse.submission.Submission submission(UUID teamId) {
        com.mathverse.submission.Submission submission = newEntity(com.mathverse.submission.Submission.class);
        ReflectionTestUtils.setField(submission, "team", teamWithId(teamId));
        return submission;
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
