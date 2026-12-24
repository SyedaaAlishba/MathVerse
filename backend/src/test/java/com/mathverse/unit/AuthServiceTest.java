package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.auth.AuthService;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private TeamRepository teamRepository;
    @Mock
    private AdminUserRepository adminUserRepository;
    @Mock
    private AuditLogService auditLogService;

    private PasswordEncoder passwordEncoder;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        authService = new AuthService(teamRepository, adminUserRepository, passwordEncoder, auditLogService);
    }

    @Test
    void authenticateTeam_succeedsForActiveTeamWithValidPassword() {
        UUID teamId = UUID.randomUUID();
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getTeamLoginId()).thenReturn("TEAM-001");
        when(team.getPasswordHash()).thenReturn(passwordEncoder.encode("SecretPass1!"));
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findByTeamLoginId("TEAM-001")).thenReturn(Optional.of(team));

        Team authenticated = authService.authenticateTeam("TEAM-001", "SecretPass1!");

        assertThat(authenticated).isSameAs(team);
        verify(auditLogService).recordTeamEvent(
                eq(team), eq("TEAM_LOGIN"), eq("TEAM"), eq(teamId), eq(Map.of("team_login_id", "TEAM-001"))
        );
    }

    @Test
    void authenticateTeam_rejectsWrongPasswordWithGenericErrorAndAuditsFailure() {
        UUID teamId = UUID.randomUUID();
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getPasswordHash()).thenReturn(passwordEncoder.encode("CorrectPass"));
        when(teamRepository.findByTeamLoginId("TEAM-001")).thenReturn(Optional.of(team));

        assertThatThrownBy(() -> authService.authenticateTeam("TEAM-001", "WrongPass"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");

        verify(auditLogService).recordSystemEvent(
                eq("TEAM_LOGIN_FAILED"), eq("TEAM"), eq(teamId), eq(Map.of("team_login_id", "TEAM-001"))
        );
    }

    @Test
    void authenticateTeam_rejectsInactiveTeamWithCorrectPassword() {
        UUID teamId = UUID.randomUUID();
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getStatus()).thenReturn(TeamStatus.INACTIVE);
        when(team.getPasswordHash()).thenReturn(passwordEncoder.encode("SecretPass1!"));
        when(teamRepository.findByTeamLoginId("TEAM-002")).thenReturn(Optional.of(team));

        assertThatThrownBy(() -> authService.authenticateTeam("TEAM-002", "SecretPass1!"))
                .isInstanceOf(com.mathverse.common.AccountInactiveException.class)
                .hasMessage(com.mathverse.common.AccountInactiveException.MESSAGE);

        verify(auditLogService).recordSystemEvent(
                eq("TEAM_LOGIN_FAILED"), eq("TEAM"), eq(teamId),
                eq(Map.of("team_login_id", "TEAM-002", "reason", "INACTIVE")));
    }

    @Test
    void authenticateTeam_rejectsInactiveTeamWithWrongPasswordAsGeneric() {
        UUID teamId = UUID.randomUUID();
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getPasswordHash()).thenReturn(passwordEncoder.encode("CorrectPass"));
        when(teamRepository.findByTeamLoginId("TEAM-002")).thenReturn(Optional.of(team));

        assertThatThrownBy(() -> authService.authenticateTeam("TEAM-002", "WrongPass"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");
    }

    @Test
    void authenticateAdmin_succeedsForActiveAdmin() {
        UUID adminId = UUID.randomUUID();
        AdminUser admin = mock(AdminUser.class);
        when(admin.getId()).thenReturn(adminId);
        when(admin.getUsername()).thenReturn("admin1");
        when(admin.getPasswordHash()).thenReturn(passwordEncoder.encode("AdminPass1!"));
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(adminUserRepository.findByUsername("admin1")).thenReturn(Optional.of(admin));

        AdminUser authenticated = authService.authenticateAdmin("admin1", "AdminPass1!");

        assertThat(authenticated).isSameAs(admin);
        verify(auditLogService).recordAdminEvent(
                eq(admin), eq("ADMIN_LOGIN"), eq("ADMIN_USER"), eq(adminId), eq(Map.of("username", "admin1"))
        );
    }

    @Test
    void authenticateAdmin_rejectsLockedOrInactiveAdmin() {
        UUID adminId = UUID.randomUUID();
        AdminUser lockedAdmin = mock(AdminUser.class);
        when(lockedAdmin.getId()).thenReturn(adminId);
        when(lockedAdmin.getStatus()).thenReturn(AdminUserStatus.LOCKED);
        when(adminUserRepository.findByUsername("admin_locked")).thenReturn(Optional.of(lockedAdmin));

        assertThatThrownBy(() -> authService.authenticateAdmin("admin_locked", "AdminPass1!"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");
    }

    // ---------------------------------------------------------------------
    // Phase 2 additive coverage: INACTIVE admin, unknown accounts, blank
    // credentials, and the password-handling contract (identifiers may be
    // trimmed; raw passwords must reach BCrypt exactly as supplied).
    // ---------------------------------------------------------------------

    @Test
    void authenticateAdmin_rejectsInactiveAdminWithGenericErrorAndAuditsFailure() {
        UUID adminId = UUID.randomUUID();
        AdminUser inactiveAdmin = mock(AdminUser.class);
        when(inactiveAdmin.getId()).thenReturn(adminId);
        when(inactiveAdmin.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(adminUserRepository.findByUsername("admin_inactive")).thenReturn(Optional.of(inactiveAdmin));

        assertThatThrownBy(() -> authService.authenticateAdmin("admin_inactive", "AdminPass1!"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");

        verify(auditLogService).recordSystemEvent(
                eq("ADMIN_LOGIN_FAILED"), eq("ADMIN_USER"), eq(adminId),
                eq(Map.of("username", "admin_inactive")));
    }

    @Test
    void authenticateAdmin_rejectsUnknownUsernameWithGenericErrorAndAuditsFailure() {
        when(adminUserRepository.findByUsername("ghost-admin")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.authenticateAdmin("ghost-admin", "AdminPass1!"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");

        verify(auditLogService).recordSystemEvent(
                eq("ADMIN_LOGIN_FAILED"), eq("ADMIN_USER"), isNull(),
                eq(Map.of("username", "ghost-admin")));
    }

    @Test
    void authenticateTeam_rejectsUnknownLoginIdWithGenericErrorAndAuditsFailure() {
        when(teamRepository.findByTeamLoginId("ghost-team")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.authenticateTeam("ghost-team", "TeamPass1!"))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");

        verify(auditLogService).recordSystemEvent(
                eq("TEAM_LOGIN_FAILED"), eq("TEAM"), isNull(),
                eq(Map.of("team_login_id", "ghost-team")));
    }

    @Test
    void authenticateAdmin_rejectsBlankPasswordWithGenericError() {
        assertThatThrownBy(() -> authService.authenticateAdmin("admin1", "   "))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");

        verify(auditLogService).recordSystemEvent(
                eq("ADMIN_LOGIN_FAILED"), eq("ADMIN_USER"), isNull(),
                eq(Map.of("reason", "MISSING_CREDENTIALS")));
    }

    @Test
    void authenticateTeam_rejectsBlankCredentialsWithGenericError() {
        assertThatThrownBy(() -> authService.authenticateTeam("  ", " "))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");

        verify(auditLogService).recordSystemEvent(
                eq("TEAM_LOGIN_FAILED"), eq("TEAM"), isNull(),
                eq(Map.of("reason", "MISSING_CREDENTIALS")));
    }

    @Test
    void authenticateAdmin_trimsUsernameButNeverTrimsRawPassword() {
        UUID adminId = UUID.randomUUID();
        String storedHash = passwordEncoder.encode("AdminPass1!");
        AdminUser admin = mock(AdminUser.class);
        when(admin.getId()).thenReturn(adminId);
        when(admin.getUsername()).thenReturn("admin1");
        when(admin.getPasswordHash()).thenReturn(storedHash);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(adminUserRepository.findByUsername("admin1")).thenReturn(Optional.of(admin));

        // A trailing space in the password must NOT be silently trimmed before BCrypt:
        // "AdminPass1! " is a different password and must fail with the generic error.
        assertThatThrownBy(() -> authService.authenticateAdmin("  admin1  ", "AdminPass1! "))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");
        verify(auditLogService).recordSystemEvent(
                eq("ADMIN_LOGIN_FAILED"), eq("ADMIN_USER"), eq(adminId),
                eq(Map.of("username", "admin1")));

        // The identifier IS trimmed before lookup: the exact password then succeeds.
        AdminUser authenticated = authService.authenticateAdmin("  admin1  ", "AdminPass1!");
        assertThat(authenticated).isSameAs(admin);
        verify(auditLogService).recordAdminEvent(
                eq(admin), eq("ADMIN_LOGIN"), eq("ADMIN_USER"), eq(adminId),
                eq(Map.of("username", "admin1")));
    }

    @Test
    void authenticateTeam_trimsLoginIdButNeverTrimsRawPassword() {
        UUID teamId = UUID.randomUUID();
        String storedHash = passwordEncoder.encode("TeamPass1!");
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getTeamLoginId()).thenReturn("TEAM-001");
        when(team.getPasswordHash()).thenReturn(storedHash);
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findByTeamLoginId("TEAM-001")).thenReturn(Optional.of(team));

        assertThatThrownBy(() -> authService.authenticateTeam("  TEAM-001  ", "TeamPass1! "))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessage("Invalid credentials");
        verify(auditLogService).recordSystemEvent(
                eq("TEAM_LOGIN_FAILED"), eq("TEAM"), eq(teamId),
                eq(Map.of("team_login_id", "TEAM-001")));

        Team authenticated = authService.authenticateTeam("  TEAM-001  ", "TeamPass1!");
        assertThat(authenticated).isSameAs(team);
        verify(auditLogService).recordTeamEvent(
                eq(team), eq("TEAM_LOGIN"), eq("TEAM"), eq(teamId),
                eq(Map.of("team_login_id", "TEAM-001")));
    }
}
