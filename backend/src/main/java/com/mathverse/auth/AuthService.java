package com.mathverse.auth;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.AccountInactiveException;
import com.mathverse.common.RateLimitExceededException;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;

@Service
public class AuthService {

    private static final String GENERIC_AUTH_ERROR = "Invalid credentials";

    private final TeamRepository teamRepository;
    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;
    private final LoginRateLimiter loginRateLimiter;

    public AuthService(
            TeamRepository teamRepository,
            AdminUserRepository adminUserRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService
    ) {
        this(teamRepository, adminUserRepository, passwordEncoder, auditLogService, new LoginRateLimiter());
    }

    @Autowired
    public AuthService(
            TeamRepository teamRepository,
            AdminUserRepository adminUserRepository,
            PasswordEncoder passwordEncoder,
            AuditLogService auditLogService,
            LoginRateLimiter loginRateLimiter
    ) {
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
        this.adminUserRepository = Objects.requireNonNull(adminUserRepository, "adminUserRepository must not be null");
        this.passwordEncoder = Objects.requireNonNull(passwordEncoder, "passwordEncoder must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.loginRateLimiter = Objects.requireNonNull(loginRateLimiter, "loginRateLimiter must not be null");
    }

    @Transactional(noRollbackFor = {BadCredentialsException.class, RateLimitExceededException.class, AccountInactiveException.class})
    public Team authenticateTeam(String teamLoginId, String rawPassword) {
        if (teamLoginId == null || teamLoginId.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            auditLogService.recordSystemEvent("TEAM_LOGIN_FAILED", "TEAM", null, Map.of("reason", "MISSING_CREDENTIALS"));
            throw new BadCredentialsException(GENERIC_AUTH_ERROR);
        }

        String normalizedId = teamLoginId.trim();
        String rateLimitKey = LoginRateLimiter.key("team", normalizedId);
        Team team = teamRepository.findByTeamLoginId(normalizedId).orElse(null);
        boolean passwordMatches = team != null && passwordEncoder.matches(rawPassword, team.getPasswordHash());
        if (!passwordMatches) {
            auditLogService.recordSystemEvent(
                    "TEAM_LOGIN_FAILED",
                    "TEAM",
                    team != null ? team.getId() : null,
                    Map.of("team_login_id", normalizedId)
            );
            if (loginRateLimiter.recordFailure(rateLimitKey)) {
                throw new RateLimitExceededException("Rate limit exceeded");
            }
            throw new BadCredentialsException(GENERIC_AUTH_ERROR);
        }

        if (team.getStatus() != TeamStatus.ACTIVE) {
            auditLogService.recordSystemEvent(
                    "TEAM_LOGIN_FAILED",
                    "TEAM",
                    team.getId(),
                    Map.of("team_login_id", normalizedId, "reason", "INACTIVE")
            );
            throw new AccountInactiveException();
        }

        loginRateLimiter.reset(rateLimitKey);
        auditLogService.recordTeamEvent(
                team,
                "TEAM_LOGIN",
                "TEAM",
                team.getId(),
                Map.of("team_login_id", team.getTeamLoginId())
        );
        return team;
    }

    @Transactional(noRollbackFor = {BadCredentialsException.class, RateLimitExceededException.class})
    public AdminUser authenticateAdmin(String username, String rawPassword) {
        if (username == null || username.isBlank() || rawPassword == null || rawPassword.isBlank()) {
            auditLogService.recordSystemEvent(
                    "ADMIN_LOGIN_FAILED", "ADMIN_USER", null, Map.of("reason", "MISSING_CREDENTIALS")
            );
            throw new BadCredentialsException(GENERIC_AUTH_ERROR);
        }

        String normalizedUsername = username.trim();
        String rateLimitKey = LoginRateLimiter.key("admin", normalizedUsername);
        AdminUser admin = adminUserRepository.findByUsername(normalizedUsername).orElse(null);
        boolean validCredentials = admin != null
                && admin.getStatus() == AdminUserStatus.ACTIVE
                && passwordEncoder.matches(rawPassword, admin.getPasswordHash());
        if (!validCredentials) {
            auditLogService.recordSystemEvent(
                    "ADMIN_LOGIN_FAILED",
                    "ADMIN_USER",
                    admin != null ? admin.getId() : null,
                    Map.of("username", normalizedUsername)
            );
            if (loginRateLimiter.recordFailure(rateLimitKey)) {
                throw new RateLimitExceededException("Rate limit exceeded");
            }
            throw new BadCredentialsException(GENERIC_AUTH_ERROR);
        }

        loginRateLimiter.reset(rateLimitKey);
        auditLogService.recordAdminEvent(
                admin,
                "ADMIN_LOGIN",
                "ADMIN_USER",
                admin.getId(),
                Map.of("username", admin.getUsername())
        );
        return admin;
    }
}
