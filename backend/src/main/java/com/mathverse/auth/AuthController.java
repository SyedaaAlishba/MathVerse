package com.mathverse.auth;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * Authentication endpoints (API Specification §3.2–3.5).
 *
 * <p>Login verifies credentials through {@link AuthService} and then establishes a
 * persistent authenticated session. The Phase 2 request/response DTO contracts are
 * unchanged. CSRF bootstrap, current identity, and logout complete the Phase 3
 * lifecycle. Responses are dedicated DTOs that cannot expose password hashes,
 * credentials, session identifiers, or other security internals.
 *
 * <p>Request bodies are never logged. All credential logic — including generic failures,
 * ACTIVE-only enforcement, BCrypt verification, and audit recording — is reused from
 * {@link AuthService} without modification.
 */
@RestController
public class AuthController {

    static final String ROLE_ADMIN = "ADMIN";
    static final String ROLE_TEAM = "TEAM";

    private final AuthService authService;
    private final AuthSessionService authSessionService;
    private final AdminUserRepository adminUserRepository;
    private final TeamRepository teamRepository;

    public AuthController(
            AuthService authService,
            AuthSessionService authSessionService,
            AdminUserRepository adminUserRepository,
            TeamRepository teamRepository
    ) {
        this.authService = Objects.requireNonNull(authService, "authService must not be null");
        this.authSessionService = Objects.requireNonNull(
                authSessionService, "authSessionService must not be null");
        this.adminUserRepository = Objects.requireNonNull(adminUserRepository, "adminUserRepository must not be null");
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
    }

    @PostMapping("/api/v1/auth/admin/login")
    public AdminLoginResponse adminLogin(
            @Valid @RequestBody AdminLoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        AdminUser admin = authService.authenticateAdmin(request.username(), request.password());
        authSessionService.establishSession(
                httpRequest,
                httpResponse,
                new AuthPrincipal(
                        admin.getId(),
                        admin.getUsername(),
                        admin.getDisplayName(),
                        AuthPrincipal.Role.ADMIN));
        return new AdminLoginResponse(
                admin.getId(), admin.getUsername(), admin.getDisplayName(), ROLE_ADMIN);
    }

    @PostMapping("/api/v1/auth/team/login")
    public TeamLoginResponse teamLogin(
            @Valid @RequestBody TeamLoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        Team team = authService.authenticateTeam(request.loginId(), request.password());
        authSessionService.establishSession(
                httpRequest,
                httpResponse,
                new AuthPrincipal(
                        team.getId(),
                        team.getTeamLoginId(),
                        team.getTeamName(),
                        AuthPrincipal.Role.TEAM));
        return new TeamLoginResponse(
                team.getId(), team.getTeamLoginId(), team.getTeamName(), ROLE_TEAM);
    }

    @GetMapping("/api/v1/auth/csrf")
    public CsrfTokenResponse csrf(CsrfToken csrfToken) {
        return new CsrfTokenResponse(
                csrfToken.getToken(),
                csrfToken.getHeaderName(),
                csrfToken.getParameterName());
    }

    /**
     * Public, non-sensitive session probe for the browser bootstrap. This lets an
     * anonymous visitor avoid a guaranteed 401 from the protected {@code /auth/me}
     * endpoint without weakening that endpoint's authorization or exposing identity
     * data here.
     */
    @GetMapping("/api/v1/auth/session")
    public AuthSessionResponse session() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean isAnonymous = auth != null && auth instanceof org.springframework.security.authentication.AnonymousAuthenticationToken;
        boolean hasSession = auth != null && !isAnonymous;
        return new AuthSessionResponse(hasSession);
    }

    @GetMapping("/api/v1/auth/me")
    public Object me(@AuthenticationPrincipal AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        return switch (principal.role()) {
            case ADMIN -> {
                AdminUser admin = adminUserRepository.findById(principal.id())
                        .orElseThrow(() -> new ForbiddenOperationException("Authorized active Admin is required"));
                if (admin.getStatus() != AdminUserStatus.ACTIVE) {
                    throw new ForbiddenOperationException("Authorized active Admin is required");
                }
                yield new AdminLoginResponse(
                        admin.getId(),
                        admin.getUsername() == null ? principal.loginId() : admin.getUsername(),
                        admin.getDisplayName() == null ? principal.displayName() : admin.getDisplayName(),
                        ROLE_ADMIN);
            }
            case TEAM -> {
                Team team = teamRepository.findById(principal.id())
                        .orElseThrow(() -> new ForbiddenOperationException("Authenticated active team is required"));
                if (team.getStatus() != TeamStatus.ACTIVE) {
                    throw new ForbiddenOperationException("Authenticated active team is required");
                }
                yield new TeamLoginResponse(
                        team.getId(),
                        team.getTeamLoginId() == null ? principal.loginId() : team.getTeamLoginId(),
                        team.getTeamName() == null ? principal.displayName() : team.getTeamName(),
                        ROLE_TEAM);
            }
        };
    }

    @PostMapping("/api/v1/auth/logout")
    public LogoutResponse logout(
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        if (principal == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        authSessionService.invalidateSession(httpRequest, httpResponse, principal);
        return new LogoutResponse("Logged out");
    }
}
