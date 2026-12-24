package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionService;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.superover.TieBreakStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CompetitionServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2027-01-15T08:00:00Z");

    @Mock
    private CompetitionRepository competitionRepository;
    @Mock
    private RoundRepository roundRepository;
    @Mock
    private TieBreakRepository tieBreakRepository;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private com.mathverse.competition.CompetitionTeamRepository competitionTeamRepository;
    @Mock
    private com.mathverse.round.RoundQuestionRepository roundQuestionRepository;
    @Mock
    private com.mathverse.question.QuestionRepository questionRepository;
    @Mock
    private com.mathverse.question.QuestionOptionRepository questionOptionRepository;
    @Mock
    private com.mathverse.team.TeamRepository teamRepository;
    @Mock
    private com.mathverse.scoring.RoundScoreRepository roundScoreRepository;
    @Mock
    private com.mathverse.round.RoundParticipationRepository roundParticipationRepository;

    private CompetitionService competitionService;
    private AdminUser activeAdmin;

    @BeforeEach
    void setUp() {
        competitionService = new CompetitionService(
                competitionRepository,
                roundRepository,
                tieBreakRepository,
                auditLogService,
                competitionTeamRepository,
                roundQuestionRepository,
                questionRepository,
                questionOptionRepository,
                teamRepository,
                roundScoreRepository,
                roundParticipationRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
        activeAdmin = mock(AdminUser.class);
        lenient().when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
    }

    @Test
    void updateStatus_allowsNotStartedToActiveAndAudits() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(compId);
        when(competition.getStatus()).thenReturn(CompetitionStatus.NOT_STARTED);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(competitionRepository.save(any(Competition.class))).thenReturn(competition);

        competitionService.updateStatus(compId, CompetitionStatus.ACTIVE, activeAdmin);

        verify(competition).setStatus(CompetitionStatus.ACTIVE);
        verify(competition).setUpdatedAt(FIXED_NOW);
        verify(auditLogService).recordAdminEvent(
                eq(activeAdmin),
                eq("COMPETITION_STATUS_UPDATED"),
                eq("COMPETITION"),
                eq(compId),
                eq(Map.of("previous_status", "NOT_STARTED", "new_status", "ACTIVE"))
        );
    }

    @Test
    void updateStatus_allowsActiveToCompletedAndAudits() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(compId);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(competitionRepository.save(any(Competition.class))).thenReturn(competition);

        competitionService.updateStatus(compId, CompetitionStatus.COMPLETED, activeAdmin);

        verify(competition).setStatus(CompetitionStatus.COMPLETED);
        verify(auditLogService).recordAdminEvent(
                eq(activeAdmin),
                eq("COMPETITION_STATUS_UPDATED"),
                eq("COMPETITION"),
                eq(compId),
                eq(Map.of("previous_status", "ACTIVE", "new_status", "COMPLETED"))
        );
    }

    @Test
    void updateStatus_completionRejectedWhenRoundIsNotPublished() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(compId))
                .thenReturn(List.of(round((short) 3, RoundStatus.ACTIVE)));

        assertThatThrownBy(() -> competitionService.updateStatus(compId, CompetitionStatus.COMPLETED, activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Round 3")
                .hasMessageContaining("RESULTS_PUBLISHED");

        verify(competitionRepository, never()).save(any(Competition.class));
        verifyNoInteractions(tieBreakRepository);
    }

    @Test
    void updateStatus_completionRejectedWhileSuperOverIsUnresolved() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(compId))
                .thenReturn(List.of(round((short) 1, RoundStatus.RESULTS_PUBLISHED)));
        when(tieBreakRepository.findByCompetitionId(compId))
                .thenReturn(List.of(tieBreak(TieBreakStatus.UNRESOLVED)));

        assertThatThrownBy(() -> competitionService.updateStatus(compId, CompetitionStatus.COMPLETED, activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Super Over");

        verify(competitionRepository, never()).save(any(Competition.class));
    }

    @Test
    void updateStatus_completionAllowedWhenRoundsPublishedAndSuperOverResolved() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(compId);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(competitionRepository.save(any(Competition.class))).thenReturn(competition);
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(compId)).thenReturn(List.of(
                round((short) 1, RoundStatus.RESULTS_PUBLISHED),
                round((short) 2, RoundStatus.RESULTS_PUBLISHED)
        ));
        when(tieBreakRepository.findByCompetitionId(compId))
                .thenReturn(List.of(tieBreak(TieBreakStatus.COMPLETED)));

        competitionService.updateStatus(compId, CompetitionStatus.COMPLETED, activeAdmin);

        verify(competition).setStatus(CompetitionStatus.COMPLETED);
    }

    @Test
    void updateStatus_completionRejectedWhileSuperOverIsReady() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(compId))
                .thenReturn(List.of(round((short) 1, RoundStatus.RESULTS_PUBLISHED)));
        when(tieBreakRepository.findByCompetitionId(compId))
                .thenReturn(List.of(tieBreak(TieBreakStatus.READY)));

        assertThatThrownBy(() -> competitionService.updateStatus(compId, CompetitionStatus.COMPLETED, activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Super Over");

        verify(competitionRepository, never()).save(any(Competition.class));
    }

    @Test
    void updateStatus_completionRejectedWhileSuperOverIsPaused() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(compId))
                .thenReturn(List.of(round((short) 1, RoundStatus.RESULTS_PUBLISHED)));
        when(tieBreakRepository.findByCompetitionId(compId))
                .thenReturn(List.of(tieBreak(TieBreakStatus.PAUSED)));

        assertThatThrownBy(() -> competitionService.updateStatus(compId, CompetitionStatus.COMPLETED, activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Super Over");

        verify(competitionRepository, never()).save(any(Competition.class));
    }

    @Test
    void updateStatus_completionRejectedWhileSuperOverIsActive() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(roundRepository.findByCompetitionIdOrderByRoundNumberAsc(compId))
                .thenReturn(List.of(round((short) 1, RoundStatus.RESULTS_PUBLISHED)));
        when(tieBreakRepository.findByCompetitionId(compId))
                .thenReturn(List.of(tieBreak(TieBreakStatus.ACTIVE)));

        assertThatThrownBy(() -> competitionService.updateStatus(compId, CompetitionStatus.COMPLETED, activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Super Over");

        verify(competitionRepository, never()).save(any(Competition.class));
    }

    @Test
    void createCompetition_whenCurrentCompleted_createsFourReadyRoundsAndAudits() {
        UUID newId = UUID.randomUUID();
        Competition current = BeanUtils.instantiateClass(Competition.class);
        ReflectionTestUtils.setField(current, "id", UUID.randomUUID());
        current.setStatus(CompetitionStatus.COMPLETED);
        when(competitionRepository.findFirstByOrderByCreatedAtDesc()).thenReturn(Optional.of(current));
        when(competitionRepository.save(any(Competition.class))).thenAnswer(invocation -> {
            Competition saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", newId);
            return saved;
        });
        when(roundRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Competition created = competitionService.createCompetition("  MathVerse Cup 2  ", activeAdmin);

        // F-08: the advisory creation lock is taken BEFORE the current
        // competition is re-read, so the gate is revalidated under the lock.
        InOrder lockOrder = inOrder(competitionRepository);
        lockOrder.verify(competitionRepository).acquireCompetitionCreationLock();
        lockOrder.verify(competitionRepository).findFirstByOrderByCreatedAtDesc();

        assertThat(created.getId()).isEqualTo(newId);
        assertThat(created.getName()).isEqualTo("MathVerse Cup 2");
        assertThat(created.getStatus()).isEqualTo(CompetitionStatus.NOT_STARTED);
        assertThat(created.getGlobalPaused()).isFalse();
        assertThat(created.getCreatedAt()).isEqualTo(FIXED_NOW);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Round>> roundsCaptor = ArgumentCaptor.forClass(List.class);
        verify(roundRepository).saveAll(roundsCaptor.capture());
        List<Round> rounds = roundsCaptor.getValue();
        assertThat(rounds).hasSize(4);
        assertThat(rounds).extracting(Round::getRoundNumber)
                .containsExactly((short) 1, (short) 2, (short) 3, (short) 4);
        assertThat(rounds).allSatisfy(round -> {
            assertThat(round.getCompetition()).isSameAs(created);
            assertThat(round.getStatus()).isEqualTo(RoundStatus.READY);
            assertThat(round.getCreatedAt()).isEqualTo(FIXED_NOW);
        });

        verify(auditLogService).recordAdminEvent(
                eq(activeAdmin),
                eq("COMPETITION_CREATED"),
                eq("COMPETITION"),
                eq(newId),
                eq(Map.of(
                        "name", "MathVerse Cup 2",
                        "round_count", 4,
                        "team_count", 0,
                        "question_count", 0
                ))
        );
    }

    @Test
    void createCompetition_rejectedWhenCurrentCompetitionIsNotCompleted() {
        Competition current = BeanUtils.instantiateClass(Competition.class);
        ReflectionTestUtils.setField(current, "id", UUID.randomUUID());
        current.setStatus(CompetitionStatus.ACTIVE);
        when(competitionRepository.findFirstByOrderByCreatedAtDesc()).thenReturn(Optional.of(current));

        assertThatThrownBy(() -> competitionService.createCompetition("Next Cup", activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("COMPLETED");

        // F-08: the ended-competition gate is re-read only after the advisory
        // creation lock is held, so a concurrent request cannot bypass it.
        InOrder lockOrder = inOrder(competitionRepository);
        lockOrder.verify(competitionRepository).acquireCompetitionCreationLock();
        lockOrder.verify(competitionRepository).findFirstByOrderByCreatedAtDesc();

        verify(competitionRepository, never()).save(any(Competition.class));
        verify(roundRepository, never()).saveAll(any());
        verify(auditLogService, never()).recordAdminEvent(any(), any(), any(), any(), anyMap());
    }

    @Test
    void createCompetition_rejectsBlankName() {
        assertThatThrownBy(() -> competitionService.createCompetition("   ", activeAdmin))
                .isInstanceOf(com.mathverse.common.InvalidRequestException.class)
                .hasMessageContaining("name is required");

        // Input validation happens before any locking/repository work, so the
        // advisory creation lock is never taken for a rejected request.
        verifyNoInteractions(competitionRepository, roundRepository, auditLogService);
    }

    @Test
    void getCompetition_whenMissing_returnsNotFoundApiProblem() {
        when(competitionRepository.findFirstByOrderByCreatedAtDesc()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> competitionService.getCompetition())
                .isInstanceOf(com.mathverse.common.ResourceNotFoundException.class);
    }

    @Test
    void getCompetition_byId_whenMissing_returnsNotFoundApiProblem() {
        UUID compId = UUID.randomUUID();
        when(competitionRepository.findById(compId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> competitionService.getCompetition(compId))
                .isInstanceOf(com.mathverse.common.ResourceNotFoundException.class);
    }

    @Test
    void updateStatus_rejectsInvalidTransition() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.COMPLETED);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));

        assertThatThrownBy(() -> competitionService.updateStatus(compId, CompetitionStatus.ACTIVE, activeAdmin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid competition status transition");
    }

    @Test
    void updateStatus_rejectsUnauthorizedOrInactiveAdmin() {
        AdminUser inactiveAdmin = mock(AdminUser.class);
        when(inactiveAdmin.getStatus()).thenReturn(AdminUserStatus.INACTIVE);

        assertThatThrownBy(() -> competitionService.updateStatus(UUID.randomUUID(), CompetitionStatus.ACTIVE, inactiveAdmin))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> competitionService.updateStatus(UUID.randomUUID(), CompetitionStatus.ACTIVE, null))
                .isInstanceOf(SecurityException.class);

        verifyNoInteractions(competitionRepository, roundRepository, tieBreakRepository, auditLogService);
    }

    // ---------------------------------------------------------------
    // Cancellation
    // ---------------------------------------------------------------

    @Test
    void cancelCompetition_allowsNotStartedToCancelledAndAudits() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(compId);
        when(competition.getStatus()).thenReturn(CompetitionStatus.NOT_STARTED);
        org.mockito.Mockito.lenient().when(competition.getGlobalPaused()).thenReturn(false);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(competitionRepository.save(any(Competition.class))).thenReturn(competition);

        Competition cancelled = competitionService.cancelCompetition(compId, activeAdmin);

        verify(competition).setStatus(CompetitionStatus.CANCELLED);
        verify(competition).setUpdatedAt(FIXED_NOW);
        verify(auditLogService).recordAdminEvent(
                eq(activeAdmin),
                eq("COMPETITION_STATUS_UPDATED"),
                eq("COMPETITION"),
                eq(compId),
                eq(Map.of("previous_status", "NOT_STARTED", "new_status", "CANCELLED"))
        );
        InOrder lockOrder = inOrder(competitionRepository);
        lockOrder.verify(competitionRepository).acquireCompetitionDeletionLock();
        lockOrder.verify(competitionRepository).findById(compId);
    }

    @Test
    void cancelCompetition_allowsPausedActiveToCancelled() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(compId);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competition.getGlobalPaused()).thenReturn(true);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));
        when(competitionRepository.save(any(Competition.class))).thenReturn(competition);

        Competition cancelled = competitionService.cancelCompetition(compId, activeAdmin);

        verify(competition).setStatus(CompetitionStatus.CANCELLED);
        verify(auditLogService).recordAdminEvent(
                eq(activeAdmin),
                eq("COMPETITION_STATUS_UPDATED"),
                eq("COMPETITION"),
                eq(compId),
                eq(Map.of("previous_status", "ACTIVE", "new_status", "CANCELLED"))
        );
    }

    @Test
    void cancelCompetition_rejectsRunningActiveCompetition() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ACTIVE);
        when(competition.getGlobalPaused()).thenReturn(false);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));

        assertThatThrownBy(() -> competitionService.cancelCompetition(compId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("running");

        verify(competitionRepository, never()).save(any(Competition.class));
        verifyNoInteractions(auditLogService);
    }

    @Test
    void cancelCompetition_rejectsCompletedCompetition() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.COMPLETED);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));

        assertThatThrownBy(() -> competitionService.cancelCompetition(compId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("terminal");

        verify(competitionRepository, never()).save(any(Competition.class));
    }

    @Test
    void cancelCompetition_rejectsArchivedCompetition() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.ARCHIVED);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));

        assertThatThrownBy(() -> competitionService.cancelCompetition(compId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("terminal");

        verify(competitionRepository, never()).save(any(Competition.class));
    }

    @Test
    void cancelCompetition_rejectsAlreadyCancelledCompetition() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.CANCELLED);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));

        assertThatThrownBy(() -> competitionService.cancelCompetition(compId, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("terminal");

        verify(competitionRepository, never()).save(any(Competition.class));
    }

    @Test
    void updateStatus_rejectsCancelTarget() {
        UUID compId = UUID.randomUUID();
        Competition competition = mock(Competition.class);
        when(competition.getStatus()).thenReturn(CompetitionStatus.NOT_STARTED);
        when(competitionRepository.findById(compId)).thenReturn(Optional.of(competition));

        assertThatThrownBy(() -> competitionService.updateStatus(compId, CompetitionStatus.CANCELLED, activeAdmin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("transition");

        verify(competitionRepository, never()).save(any(Competition.class));
    }

    private static Round round(short number, RoundStatus status) {
        Round round = BeanUtils.instantiateClass(Round.class);
        round.setRoundNumber(number);
        round.setStatus(status);
        return round;
    }

    private static TieBreak tieBreak(TieBreakStatus status) {
        TieBreak tieBreak = BeanUtils.instantiateClass(TieBreak.class);
        tieBreak.setStatus(status);
        return tieBreak;
    }
}
