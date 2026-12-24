package com.mathverse.auth;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.audit.AuditLogService;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Owns the explicit Spring Security 6 session lifecycle for Phase 3.
 *
 * <p>Spring Security 6 defaults to explicit context saving. A login therefore has to
 * populate the security context, run the session authentication strategy once, and
 * persist the context through the shared repository. Logout reverses that lifecycle,
 * records actor-attributed audit history, invalidates the session, and expires the
 * configured session cookie.
 */
@Service
public class AuthSessionService {

    static final String ADMIN_ENTITY_TYPE = "ADMIN_USER";
    static final String TEAM_ENTITY_TYPE = "TEAM";
    static final String ADMIN_LOGOUT_ACTION = "ADMIN_LOGOUT";
    static final String TEAM_LOGOUT_ACTION = "TEAM_LOGOUT";

    private final SecurityContextRepository securityContextRepository;
    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final AdminUserRepository adminUserRepository;
    private final TeamRepository teamRepository;
    private final AuditLogService auditLogService;
    private final TeamSessionRegistry teamSessionRegistry;
    private final String cookieName;
    private final String cookiePath;
    private final boolean cookieHttpOnly;
    private final boolean cookieSecure;
    private final String cookieSameSite;
    private final String cookieDomain;

    public AuthSessionService(
            SecurityContextRepository securityContextRepository,
            SessionAuthenticationStrategy sessionAuthenticationStrategy,
            AdminUserRepository adminUserRepository,
            TeamRepository teamRepository,
            AuditLogService auditLogService,
            TeamSessionRegistry teamSessionRegistry,
            @Value("${server.servlet.session.cookie.name:MV_SESSION}") String cookieName,
            @Value("${server.servlet.session.cookie.path:/}") String cookiePath,
            @Value("${server.servlet.session.cookie.http-only:true}") boolean cookieHttpOnly,
            @Value("${server.servlet.session.cookie.secure:false}") boolean cookieSecure,
            @Value("${server.servlet.session.cookie.same-site:Lax}") String cookieSameSite,
            @Value("${server.servlet.session.cookie.domain:}") String cookieDomain
    ) {
        this.securityContextRepository = Objects.requireNonNull(
                securityContextRepository, "securityContextRepository must not be null");
        this.sessionAuthenticationStrategy = Objects.requireNonNull(
                sessionAuthenticationStrategy, "sessionAuthenticationStrategy must not be null");
        this.adminUserRepository = Objects.requireNonNull(
                adminUserRepository, "adminUserRepository must not be null");
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.teamSessionRegistry = Objects.requireNonNull(
                teamSessionRegistry, "teamSessionRegistry must not be null");
        this.cookieName = normalize(cookieName, "MV_SESSION");
        this.cookiePath = normalize(cookiePath, "/");
        this.cookieHttpOnly = cookieHttpOnly;
        this.cookieSecure = cookieSecure;
        this.cookieSameSite = normalize(cookieSameSite, "Lax");
        this.cookieDomain = cookieDomain == null ? "" : cookieDomain.trim();
    }

    /**
     * Establishes an authenticated session after credentials have already been verified.
     *
     * <p>Order matters: the context is populated first, the shared session strategy runs
     * exactly once (session fixation protection followed by CSRF token rotation), and
     * then the context is explicitly saved through the shared repository.
     */
    public void establishSession(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthPrincipal principal
    ) {
        Objects.requireNonNull(principal, "principal must not be null");

        Authentication authentication = new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority(principal.authority())));

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);

        sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
        securityContextRepository.saveContext(context, request, response);

        // Session-id rotation (session fixation protection) does not replace the
        // session object; (re)register which team, if any, this session belongs to.
        HttpSession session = request.getSession();
        teamSessionRegistry.deregisterSession(session);
        if (principal.role() == AuthPrincipal.Role.TEAM) {
            teamSessionRegistry.registerTeamSession(principal.id(), session);
        }
    }

    /**
     * Logs out an authenticated principal without exposing or logging session material.
     */
    public void invalidateSession(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthPrincipal principal
    ) {
        Objects.requireNonNull(principal, "principal must not be null");

        recordLogoutAudit(principal);
        SecurityContextHolder.clearContext();

        HttpSession session = request.getSession(false);
        if (session != null) {
            teamSessionRegistry.deregisterSession(session);
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // Concurrently invalidated or expired session is already logged out.
            }
        }

        expireSessionCookie(response);
    }

    private void recordLogoutAudit(AuthPrincipal principal) {
        UUID actorId = principal.id();
        switch (principal.role()) {
            case ADMIN -> adminUserRepository.findById(actorId)
                    .ifPresentOrElse(
                            admin -> recordAdminLogout(admin),
                            () -> recordMissingActor(ADMIN_LOGOUT_ACTION, ADMIN_ENTITY_TYPE, actorId, "ADMIN"));
            case TEAM -> teamRepository.findById(actorId)
                    .ifPresentOrElse(
                            team -> recordTeamLogout(team),
                            () -> recordMissingActor(TEAM_LOGOUT_ACTION, TEAM_ENTITY_TYPE, actorId, "TEAM"));
        }
    }

    private void recordAdminLogout(AdminUser admin) {
        auditLogService.recordAdminEvent(
                admin,
                ADMIN_LOGOUT_ACTION,
                ADMIN_ENTITY_TYPE,
                admin.getId(),
                Map.of());
    }

    private void recordTeamLogout(Team team) {
        auditLogService.recordTeamEvent(
                team,
                TEAM_LOGOUT_ACTION,
                TEAM_ENTITY_TYPE,
                team.getId(),
                Map.of());
    }

    private void recordMissingActor(String action, String entityType, UUID actorId, String actorRole) {
        auditLogService.recordSystemEvent(
                action,
                entityType,
                actorId,
                Map.of("actor_role", actorRole));
    }

    private void expireSessionCookie(HttpServletResponse response) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(cookieName, "")
                .path(cookiePath)
                .maxAge(Duration.ZERO)
                .httpOnly(cookieHttpOnly)
                .secure(cookieSecure)
                .sameSite(cookieSameSite);
        if (!cookieDomain.isEmpty()) {
            builder.domain(cookieDomain);
        }
        response.addHeader(HttpHeaders.SET_COOKIE, builder.build().toString());
    }

    private static String normalize(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.trim();
    }
}
