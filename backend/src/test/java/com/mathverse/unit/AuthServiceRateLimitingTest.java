package com.mathverse.unit;

import com.mathverse.admin.AdminUserRepository;
import com.mathverse.audit.AuditLogService;
import com.mathverse.auth.AuthService;
import com.mathverse.auth.LoginRateLimiter;
import com.mathverse.common.RateLimitExceededException;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthServiceRateLimitingTest {

    private static final String CORRECT_PASSWORD = "CorrectPass1!";
    private static final String WRONG_PASSWORD = "WrongPass1!";

    @Test
    void repeatedFailedTeamLogins_areThrottled_butCorrectLoginCanResetAndSucceed() {
        TeamRepository teamRepository = mock(TeamRepository.class);
        AdminUserRepository adminUserRepository = mock(AdminUserRepository.class);
        AuditLogService auditLogService = mock(AuditLogService.class);
        Team team = activeTeam("TEAM-001");
        when(teamRepository.findByTeamLoginId("TEAM-001")).thenReturn(Optional.of(team));

        AuthService authService = new AuthService(
                teamRepository,
                adminUserRepository,
                testPasswordEncoder(),
                auditLogService,
                new LoginRateLimiter(LoginRateLimiter.MAX_FAILED_ATTEMPTS,
                        LoginRateLimiter.FAILED_ATTEMPT_WINDOW, Clock.systemUTC()));

        for (int attempt = 1; attempt <= LoginRateLimiter.MAX_FAILED_ATTEMPTS; attempt++) {
            assertThatThrownBy(() -> authService.authenticateTeam("TEAM-001", WRONG_PASSWORD))
                    .isInstanceOf(BadCredentialsException.class)
                    .hasMessage("Invalid credentials");
        }
        assertThatThrownBy(() -> authService.authenticateTeam("TEAM-001", WRONG_PASSWORD))
                .isInstanceOf(RateLimitExceededException.class);

        // A correct-password attempt verifies credentials; success resets the
        // failed-attempt key, and legitimate login is not permanently locked.
        assertThat(authService.authenticateTeam("TEAM-001", CORRECT_PASSWORD)).isSameAs(team);
        assertThatThrownBy(() -> authService.authenticateTeam("TEAM-001", WRONG_PASSWORD))
                .isInstanceOf(BadCredentialsException.class);
    }

    @Test
    void legitimateHighVolumeCorrectLogins_areNotRateLimited() {
        TeamRepository teamRepository = mock(TeamRepository.class);
        Team team = activeTeam("TEAM-001");
        when(teamRepository.findByTeamLoginId(anyString())).thenReturn(Optional.of(team));
        AuthService authService = new AuthService(
                teamRepository,
                mock(AdminUserRepository.class),
                testPasswordEncoder(),
                mock(AuditLogService.class),
                new LoginRateLimiter(1, Duration.ofMinutes(5), Clock.systemUTC()));

        // More than any legitimate single team needs; correct logins never add
        // failed-attempt pressure. Session establishment is separate in AuthController.
        for (int i = 0; i < 50; i++) {
            assertThat(authService.authenticateTeam("TEAM-001", CORRECT_PASSWORD)).isSameAs(team);
        }
    }

    @Test
    void rateLimitingDoesNotLeakCredentialsOrAccountDataInPublicFailure() {
        RateLimitExceededException exception = new RateLimitExceededException(
                "TEAM-001 CorrectPass1! WrongPass1! SQL password answer key");
        assertThat(exception.publicMessage()).isEqualTo("Rate limit exceeded");
        assertThat(exception.code()).isEqualTo("RATE_LIMIT_EXCEEDED");
        assertThat(exception.status().value()).isEqualTo(429);
        assertThat(exception.publicMessage())
                .doesNotContain("TEAM-001", CORRECT_PASSWORD, WRONG_PASSWORD,
                        "SQL", "password", "answer key");
    }

    private static Team activeTeam(String loginId) {
        Team team = mock(Team.class);
        UUID teamId = UUID.randomUUID();
        when(team.getId()).thenReturn(teamId);
        when(team.getTeamLoginId()).thenReturn(loginId);
        when(team.getPasswordHash()).thenReturn("stored-hash");
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        return team;
    }

    private static PasswordEncoder testPasswordEncoder() {
        return new PasswordEncoder() {
            @Override
            public String encode(CharSequence rawPassword) {
                return "stored-hash";
            }

            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                return CORRECT_PASSWORD.contentEquals(rawPassword);
            }
        };
    }
}
