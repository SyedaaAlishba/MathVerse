package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.auth.TeamSessionRegistry;
import com.mathverse.team.Team;
import com.mathverse.team.TeamMemberRepository;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamService;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamServiceStatusSessionInvalidationTest {

    @Mock private TeamRepository teamRepository;
    @Mock private TeamMemberRepository teamMemberRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AuditLogService auditLogService;
    @Mock private TeamSessionRegistry teamSessionRegistry;

    private TeamService teamService;
    private AdminUser activeAdmin;
    private UUID teamId;
    private Team team;

    @BeforeEach
    void setUp() {
        teamService = new TeamService(teamRepository, teamMemberRepository, passwordEncoder, auditLogService, teamSessionRegistry);
        activeAdmin = mock(AdminUser.class);
        lenient().when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        teamId = UUID.randomUUID();
        team = mock(Team.class);
        lenient().when(team.getId()).thenReturn(teamId);
    }

    @Test
    void deactivation_invalidatesOnlyTargetTeamSessions_afterCommit() {
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.save(any(Team.class))).thenAnswer(inv -> inv.getArgument(0));

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            teamService.updateTeamStatus(teamId, TeamStatus.INACTIVE, activeAdmin);
            verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(teamSessionRegistry).invalidateTeamSessions(teamId);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void activation_doesNotInvalidateSessions() {
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(team.getStatus()).thenReturn(TeamStatus.INACTIVE);
        when(teamRepository.save(any(Team.class))).thenAnswer(inv -> inv.getArgument(0));

        teamService.updateTeamStatus(teamId, TeamStatus.ACTIVE, activeAdmin);

        verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
    }

    @Test
    void sameStatusUpdate_doesNotInvalidateSessions() {
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);

        teamService.updateTeamStatus(teamId, TeamStatus.ACTIVE, activeAdmin);

        verifyNoInteractions(teamSessionRegistry);
        verify(teamRepository, never()).save(any());
    }

    @Test
    void failedDeactivation_auditFailure_doesNotInvalidateSessions() {
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.save(any(Team.class))).thenAnswer(inv -> inv.getArgument(0));
        doThrow(new RuntimeException("audit failed")).when(auditLogService).recordAdminEvent(
                eq(activeAdmin), eq("TEAM_STATUS_UPDATED"), eq("TEAM"), eq(teamId), anyMap());

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> teamService.updateTeamStatus(teamId, TeamStatus.INACTIVE, activeAdmin))
                    .isInstanceOf(RuntimeException.class);
            verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            for (TransactionSynchronization sync : syncs) {
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}