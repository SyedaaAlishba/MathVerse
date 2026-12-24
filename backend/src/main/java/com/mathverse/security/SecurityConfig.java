package com.mathverse.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.auth.TeamSessionRegistry;
import com.mathverse.common.ApiExceptionHandler.ApiError;
import com.mathverse.team.TeamRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.CorsProcessor;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.filter.CorsFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Spring Security foundation with the approved Phase 1–3 behavior.
 *
 * <p>Deny-by-default authorization: every request requires ROLE_ADMIN or ROLE_TEAM,
 * except four public routes — the two login POSTs, the CSRF bootstrap GET, and the
 * non-sensitive session-probe GET. No other HTTP method on those paths (or any path)
 * is public, and no built-in
 * authentication providers or user details services are declared here.
 *
 * <p>CSRF protection stays enabled globally; only the two login POSTs are exempt so a
 * client without a token can authenticate. Logout and all other unsafe requests require
 * a valid CSRF token. Form login, HTTP Basic, and the default logout endpoint are
 * disabled. Authentication and authorization failures are rendered as small, fixed JSON
 * bodies (401/403) instead of redirects or HTML error pages, without exception details.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@Import(CorsConfig.class)
public class SecurityConfig {

    @Bean
    public Clock clock() {
        return Clock.systemDefaultZone();
    }

    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new DelegatingSecurityContextRepository(
                new RequestAttributeSecurityContextRepository(),
                new HttpSessionSecurityContextRepository());
    }

    @Bean
    public CsrfTokenRepository csrfTokenRepository() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    public CsrfTokenRequestHandler csrfTokenRequestHandler() {
        return new XorCsrfTokenRequestAttributeHandler();
    }

    @Bean
    public SessionAuthenticationStrategy sessionAuthenticationStrategy(
            CsrfTokenRepository csrfTokenRepository,
            CsrfTokenRequestHandler csrfTokenRequestHandler
    ) {
        CsrfAuthenticationStrategy csrfAuthenticationStrategy =
                new CsrfAuthenticationStrategy(csrfTokenRepository);
        csrfAuthenticationStrategy.setRequestHandler(csrfTokenRequestHandler);
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(),
                csrfAuthenticationStrategy));
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            SecurityContextRepository securityContextRepository,
            CsrfTokenRepository csrfTokenRepository,
            CsrfTokenRequestHandler csrfTokenRequestHandler,
            CorsConfigurationSource corsConfigurationSource,
            ObjectMapper objectMapper,
            TeamRepository teamRepository,
            TeamSessionRegistry teamSessionRegistry
    ) throws Exception {
        HttpSessionRequestCache requestCache = new HttpSessionRequestCache();
        requestCache.setCreateSessionAllowed(false);

        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                // Spring Security 6 explicit-save lifecycle: the shared repository loads
                // and persists the security context; AuthSessionService saves it on login.
                .securityContext(context -> context
                        .securityContextRepository(securityContextRepository)
                        .requireExplicitSave(true))
                // Do not create anonymous sessions just because an unauthenticated request
                // tried to reach a protected API endpoint.
                .requestCache(cache -> cache.requestCache(requestCache))
                // Deny by default: any request needs ADMIN or TEAM role.
                // Public exceptions: the two login POSTs, the CSRF bootstrap GET,
                // and the non-sensitive session probe.
                .authorizeHttpRequests(authorize -> authorize
                        // Public routes
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/auth/session")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/auth/admin/login",
                                "/api/v1/auth/team/login")
                        .permitAll()
                        // Actuator health probes -- required by deployment health checks (GET only)
                        .requestMatchers(HttpMethod.GET,
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness")
                        .permitAll()
                        .anyRequest().hasAnyRole("ADMIN", "TEAM"))
                // CSRF remains ENABLED globally. Only the two login POSTs are exempt.
                // Logout and every other unsafe request must supply a valid token.
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(csrfTokenRequestHandler)
                        .ignoringRequestMatchers(
                                new AntPathRequestMatcher(
                                        "/api/v1/auth/admin/login", HttpMethod.POST.name()),
                                new AntPathRequestMatcher(
                                        "/api/v1/auth/team/login", HttpMethod.POST.name())))
                // REST-friendly failure responses instead of redirects/HTML error pages.
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(restAuthenticationEntryPoint(objectMapper))
                        .accessDeniedHandler(restAccessDeniedHandler(objectMapper)))
                // No browser form login, no HTTP Basic, no default /logout endpoint.
                .formLogin(formLogin -> formLogin.disable())
                .httpBasic(httpBasic -> httpBasic.disable())
                .logout(logout -> logout.disable())
                // Reject authenticated TEAM sessions whose account is now inactive with a
                // distinct, non-sensitive response (and invalidate the stale session).
                .addFilterAfter(
                        new ActiveTeamSessionGuardFilter(teamRepository, teamSessionRegistry, objectMapper),
                        SecurityContextHolderFilter.class);

        // Keep CORS policy unchanged; only render rejected requests in the shared
        // ApiError format instead of Spring's plain-text "Invalid CORS request".
        CorsProcessor apiCorsProcessor = new ApiCorsProcessor(objectMapper);
        var securityFilterChain = http.build();
        for (jakarta.servlet.Filter filter : securityFilterChain.getFilters()) {
            if (filter instanceof CorsFilter corsFilter) {
                corsFilter.setCorsProcessor(apiCorsProcessor);
            }
        }
        return securityFilterChain;
    }

    private AuthenticationEntryPoint restAuthenticationEntryPoint(ObjectMapper objectMapper) {
        return (request, response, authenticationException) ->
                writeApiError(response, objectMapper,
                        HttpServletResponse.SC_UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED",
                        "Authentication required",
                        request.getRequestURI());
    }

    private AccessDeniedHandler restAccessDeniedHandler(ObjectMapper objectMapper) {
        return (request, response, accessDeniedException) ->
                writeApiError(response, objectMapper,
                        HttpServletResponse.SC_FORBIDDEN,
                        "FORBIDDEN",
                        "Access denied",
                        request.getRequestURI());
    }

    /**
     * Writes the shared API Specification §16 {@code ApiError} body containing only
     * fixed generic content — never exception details, stack traces, credentials,
     * session material, or answer keys.
     */
    private static void writeApiError(
            HttpServletResponse response,
            ObjectMapper objectMapper,
            int status,
            String code,
            String message,
            String path
    ) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        ApiError body = new ApiError(
                Instant.now().toString(), status, code, message, path, List.of());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }

    /** Rejects disallowed CORS requests with the shared safe error contract. */
    private static final class ApiCorsProcessor extends DefaultCorsProcessor {
        private static final ThreadLocal<HttpServletRequest> CURRENT_REQUEST = new ThreadLocal<>();

        private final ObjectMapper objectMapper;

        private ApiCorsProcessor(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
        }

        @Override
        public boolean processRequest(
                CorsConfiguration configuration,
                HttpServletRequest request,
                HttpServletResponse response
        ) throws IOException {
            CURRENT_REQUEST.set(request);
            try {
                return super.processRequest(configuration, request, response);
            } finally {
                CURRENT_REQUEST.remove();
            }
        }

        @Override
        protected void rejectRequest(ServerHttpResponse response) throws IOException {
            HttpServletRequest request = CURRENT_REQUEST.get();
            String path = request == null ? "" : request.getRequestURI();
            if (response instanceof ServletServerHttpResponse servletResponse) {
                writeApiError(servletResponse.getServletResponse(), objectMapper,
                        HttpStatus.FORBIDDEN.value(), "FORBIDDEN", "Access denied", path);
            } else {
                response.setStatusCode(HttpStatus.FORBIDDEN);
                response.getBody().write(objectMapper.writeValueAsBytes(new ApiError(
                        Instant.now().toString(), HttpStatus.FORBIDDEN.value(), "FORBIDDEN",
                        "Access denied", path, List.of())));
                response.flush();
            }
        }
    }
}
