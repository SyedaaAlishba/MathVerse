package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.auth.TeamSessionRegistry;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.team.Team;
import com.mathverse.team.TeamMemberRepository;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamService;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamServiceSessionInvalidationTest {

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
        teamService = new TeamService(
                teamRepository, teamMemberRepository, passwordEncoder, auditLogService, teamSessionRegistry);
        activeAdmin = mock(AdminUser.class);
        org.mockito.Mockito.lenient().when(activeAdmin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        teamId = UUID.randomUUID();
        team = mock(Team.class);
        org.mockito.Mockito.lenient().when(team.getId()).thenReturn(teamId);
        org.mockito.Mockito.lenient().when(team.getTeamLoginId()).thenReturn("TEAM-RESET");
    }

    @Test
    void successfulReset_invalidatesOnlyThatTeamsSessions() {
        givenTeamFoundAndSaved();
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("new-hash");

        teamService.resetTeamPassword(teamId, "NewSecurePass99!", "Account recovery", activeAdmin);

        verify(teamSessionRegistry).invalidateTeamSessions(teamId);
    }

    @Test
    void successfulReset_inActiveTransaction_invalidatesOnlyAfterCommit() {
        givenTeamFoundAndSaved();
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("new-hash");

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            teamService.resetTeamPassword(teamId, "NewSecurePass99!", "Account recovery", activeAdmin);

            verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
            List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
            // Fire afterCommit exactly as Spring does on successful commit.
            for (TransactionSynchronization synchronization : synchronizations) {
                synchronization.afterCommit();
            }
            verify(teamSessionRegistry).invalidateTeamSessions(teamId);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void resetFailure_blankPassword_doesNotInvalidateSessions() {
        assertThatThrownBy(() -> teamService.resetTeamPassword(teamId, " ", "Account recovery", activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
        verifyNoInteractions(teamSessionRegistry);
    }

    @Test
    void resetFailure_blankReason_doesNotInvalidateSessions() {
        assertThatThrownBy(() -> teamService.resetTeamPassword(teamId, "NewSecurePass99!", " ", activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
        verifyNoInteractions(teamSessionRegistry);
    }

    @Test
    void resetFailure_overlongPassword_doesNotInvalidateSessions() {
        assertThatThrownBy(() -> teamService.resetTeamPassword(teamId, "p".repeat(73), "Reason", activeAdmin))
                .isInstanceOf(InvalidRequestException.class);
        verifyNoInteractions(teamSessionRegistry);
    }

    @Test
    void resetFailure_teamNotFound_doesNotInvalidateSessions() {
        when(teamRepository.findById(teamId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> teamService.resetTeamPassword(teamId, "NewSecurePass99!", "Reason", activeAdmin))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
    }

    @Test
    void resetFailure_unauthorizedAdmin_doesNotInvalidateSessions() {
        AdminUser inactiveAdmin = mock(AdminUser.class);
        when(inactiveAdmin.getStatus()).thenReturn(AdminUserStatus.INACTIVE);

        assertThatThrownBy(() -> teamService.resetTeamPassword(
                teamId, "NewSecurePass99!", "Reason", inactiveAdmin))
                .isInstanceOf(ForbiddenOperationException.class);
        verifyNoInteractions(teamSessionRegistry);
    }

    @Test
    void resetFailure_repositorySaveFailure_doesNotInvalidateSessions() {
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("new-hash");
        when(teamRepository.save(any(Team.class))).thenThrow(new RuntimeException("db write failed"));

        assertThatThrownBy(() -> teamService.resetTeamPassword(teamId, "NewSecurePass99!", "Reason", activeAdmin))
                .isInstanceOf(RuntimeException.class);
        verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
    }

    @Test
    void resetFailure_auditFailure_doesNotInvalidateSessions_andNoSynchronizationRegistered() {
        givenTeamFoundAndSaved();
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("new-hash");
        doThrow(new RuntimeException("audit failed")).when(auditLogService).recordAdminEvent(
                eq(activeAdmin), eq("ACCOUNT_RECOVERY_COMPLETED"), eq("TEAM"), eq(teamId), anyMap());

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> teamService.resetTeamPassword(teamId, "NewSecurePass99!", "Reason", activeAdmin))
                    .isInstanceOf(RuntimeException.class);
            verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
            // No invalidation synchronization was registered; rollback would run nothing.
            List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
            for (TransactionSynchronization synchronization : synchronizations) {
                synchronization.afterCommit(); // would only run on commit; nothing registered
            }
            verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void resetFailure_rollbackAfterMethodReturn_doesNotRunRegisteredInvalidation() {
        givenTeamFoundAndSaved();
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("new-hash");

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            teamService.resetTeamPassword(teamId, "NewSecurePass99!", "Reason", activeAdmin);
            // Simulate commit failure / rollback: afterCompletion runs but afterCommit does not.
            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(teamSessionRegistry, never()).invalidateTeamSessions(any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void resetPassword_doesNotTouchAnyOtherInvalidationTargets_orStatusRules() {
        givenTeamFoundAndSaved();
        when(passwordEncoder.encode(any(CharSequence.class))).thenReturn("new-hash");

        teamService.resetTeamPassword(teamId, "NewSecurePass99!", "Reason", activeAdmin);

        verify(team, never()).setStatus(any());
        verify(team).setPasswordHash(anyString());
        verify(team).setUpdatedAt(any());
        verify(teamSessionRegistry).invalidateTeamSessions(teamId);
    }

    private void givenTeamFoundAndSaved() {
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        when(teamRepository.save(any(Team.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }
}
