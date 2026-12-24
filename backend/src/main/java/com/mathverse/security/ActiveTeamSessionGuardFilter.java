package com.mathverse.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.auth.TeamSessionRegistry;
import com.mathverse.common.AccountInactiveException;
import com.mathverse.common.ApiExceptionHandler;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Rejects authenticated TEAM principals whose account is no longer active.
 *
 * <p>Registered exactly once in the Spring Security filter chain by {@link SecurityConfig}
 * (after {@link SecurityContextHolderFilter}) so it runs with an established security
 * context but is not auto-registered as a servlet filter.
 */
public class ActiveTeamSessionGuardFilter extends OncePerRequestFilter {

    private final TeamRepository teamRepository;
    private final TeamSessionRegistry teamSessionRegistry;
    private final ObjectMapper objectMapper;

    public ActiveTeamSessionGuardFilter(
            TeamRepository teamRepository,
            TeamSessionRegistry teamSessionRegistry,
            ObjectMapper objectMapper
    ) {
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
        this.teamSessionRegistry = Objects.requireNonNull(teamSessionRegistry, "teamSessionRegistry must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthPrincipal principal)
                || principal.role() != AuthPrincipal.Role.TEAM || principal.id() == null) {
            filterChain.doFilter(request, response);
            return;
        }

        boolean active = teamRepository.findById(principal.id())
                .map(team -> team.getStatus() == TeamStatus.ACTIVE)
                .orElse(false);
        if (active) {
            filterChain.doFilter(request, response);
            return;
        }

        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            teamSessionRegistry.deregisterSession(session);
            try {
                session.removeAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
            } catch (IllegalStateException ignored) {
                // Session already invalidated.
            }
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // Session already invalidated.
            }
        }

        response.setStatus(AccountInactiveException.HTTP_STATUS.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        ApiExceptionHandler.ApiError body = new ApiExceptionHandler.ApiError(
                Instant.now().toString(),
                AccountInactiveException.HTTP_STATUS.value(),
                AccountInactiveException.CODE,
                AccountInactiveException.MESSAGE,
                request.getRequestURI(),
                List.of());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}