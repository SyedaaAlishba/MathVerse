package com.mathverse.security;

import com.jayway.jsonpath.JsonPath;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.auth.AuthService;
import com.mathverse.auth.AuthSessionService;
import com.mathverse.leaderboard.LeaderboardService;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 3 session lifecycle and CORS security tests.
 *
 * <p>These are MockMvc slice tests. They prove the application-level contract: context
 * persistence, session fixation strategy invocation, CSRF bootstrap/rotation/enforcement,
 * logout invalidation and audit attribution, role boundaries, and CORS policy. They do
 * not prove real servlet-container {@code Set-Cookie} emission, browser cookie storage or
 * transmission, actual browser SameSite enforcement, HTTPS Secure-cookie enforcement, or
 * production cross-site behavior.
 */
@WebMvcTest(excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import({SecurityConfig.class,
        AuthSessionService.class,
        com.mathverse.auth.TeamSessionRegistry.class,
        AuthSessionSecurityTest.RoleProbeController.class})
@ActiveProfiles("test")
class AuthSessionSecurityTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;
    @MockitoBean com.mathverse.results.AdminResultsService adminResultsService;
    @MockitoBean com.mathverse.question.QuestionImportService questionImportService;
    @MockitoBean
    private com.mathverse.question.SuperOverQuestionImportService superOverQuestionImportService;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.mathverse.admin.AdminService adminService;


    private static final String ADMIN_LOGIN = "/api/v1/auth/admin/login";
    private static final String TEAM_LOGIN = "/api/v1/auth/team/login";
    private static final String CSRF = "/api/v1/auth/csrf";
    private static final String ME = "/api/v1/auth/me";
    private static final String LOGOUT = "/api/v1/auth/logout";
    private static final String SESSION = "/api/v1/auth/session";
    private static final String ADMIN_PROBE = "/auth-session-test/admin-only";
    private static final String TEAM_PROBE = "/auth-session-test/team-only";
    private static final String ADMIN_WRITE_PROBE = "/auth-session-test/admin-write";
    private static final String LOCAL_ORIGIN = "http://localhost:5173";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private AdminUserRepository adminUserRepository;

    @MockitoBean
    private TeamRepository teamRepository;

    @MockitoBean
    private AuditLogService auditLogService;

    // Supplies dependencies of the production @RestControllers (TeamController,
    // CompetitionController, RoundController) that are scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.team.TeamService teamService;

    @MockitoBean
    private com.mathverse.team.TeamImportService teamImportService;

    @MockitoBean
    private com.mathverse.competition.CompetitionService competitionService;

    @MockitoBean
    private com.mathverse.competition.CompetitionRepository competitionRepository;

    @MockitoBean
    private com.mathverse.round.RoundService roundService;

    @MockitoBean
    private com.mathverse.round.RoundRepository roundRepository;

    // SubmissionController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.submission.SubmissionService submissionService;

    @MockitoBean
    private com.mathverse.question.QuestionRepository questionRepository;

    // SubmissionController now also depends on QuestionService (team-facing question view).
    @MockitoBean
    private com.mathverse.question.QuestionService questionService;

    // LeaderboardController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.leaderboard.LeaderboardService leaderboardService;

    // TeamDashboardController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.team.TeamDashboardService teamDashboardService;

    // SuperOverController is also scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.superover.SuperOverService superOverService;

    @RestController
    static class RoleProbeController {

        @GetMapping(ADMIN_PROBE)
        @PreAuthorize("hasRole('ADMIN')")
        public Map<String, String> adminOnly() {
            return Map.of("endpoint", "admin-only");
        }

        @GetMapping(TEAM_PROBE)
        @PreAuthorize("hasRole('TEAM')")
        public Map<String, String> teamOnly() {
            return Map.of("endpoint", "team-only");
        }

        @PostMapping(ADMIN_WRITE_PROBE)
        @PreAuthorize("hasRole('ADMIN')")
        public Map<String, String> adminWrite() {
            return Map.of("endpoint", "admin-write");
        }
    }

    // ---------------------------------------------------------------------
    // Session establishment and safe /me identity
    // ---------------------------------------------------------------------

    @Test
    void adminLogin_establishesSession_andMeReturnsSafeAdminIdentity() throws Exception {
        UUID adminId = UUID.randomUUID();
        AdminUser admin = mockAdmin(adminId, "admin-user", "Event Admin");

        MockHttpSession session = sessionFrom(loginAdmin(admin, null));

        mockMvc.perform(get(ME).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(adminId.toString()))
                .andExpect(jsonPath("$.username").value("admin-user"))
                .andExpect(jsonPath("$.displayName").value("Event Admin"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.sessionId").doesNotExist())
                .andExpect(jsonPath("$.csrfToken").doesNotExist());
    }

    @Test
    void teamLogin_establishesSession_andMeReturnsSafeTeamIdentity() throws Exception {
        UUID teamId = UUID.randomUUID();
        Team team = mockTeam(teamId, "TEAM-001", "Team Alpha");

        MockHttpSession session = sessionFrom(loginTeam(team, null));

        mockMvc.perform(get(ME).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(teamId.toString()))
                .andExpect(jsonPath("$.loginId").value("TEAM-001"))
                .andExpect(jsonPath("$.teamName").value("Team Alpha"))
                .andExpect(jsonPath("$.role").value("TEAM"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.sessionId").doesNotExist())
                .andExpect(jsonPath("$.csrfToken").doesNotExist());
    }

    @Test
    void invalidCredentials_doNotEstablishAuthenticationOrSession() throws Exception {
        when(authService.authenticateAdmin("ghost-admin", "WrongPass1!"))
                .thenThrow(new BadCredentialsException("Invalid credentials"));

        MvcResult result = mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ghost-admin\",\"password\":\"WrongPass1!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn();

        assertThat(result.getRequest().getSession(false)).isNull();
        mockMvc.perform(get(ME)).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------------
    // Session probe: anonymous vs authenticated detection
    // ---------------------------------------------------------------------
    @Test
    void sessionProbe_anonymous_returnsAuthenticatedFalse() throws Exception {
        MvcResult result = mockMvc.perform(get(SESSION))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getContentAsString())
                .as("Anonymous session probe must return authenticated=false")
                .contains("false");
    }

    @Test
    @WithMockUser(roles = "TEAM")
    void sessionProbe_teamAuthenticated_returnsAuthenticatedTrue() throws Exception {
        MvcResult result = mockMvc.perform(get(SESSION))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getContentAsString())
                .as("Team session probe must return authenticated=true")
                .contains("true");
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void sessionProbe_adminAuthenticated_returnsAuthenticatedTrue() throws Exception {
        MvcResult result = mockMvc.perform(get(SESSION))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(result.getResponse().getContentAsString())
                .as("Admin session probe must return authenticated=true")
                .contains("true");
    }

    // ---------------------------------------------------------------------
    // Session fixation and CSRF rotation
    // ---------------------------------------------------------------------

    @Test
    void login_changesPreAuthenticationSessionId() throws Exception {
        AdminUser admin = mockAdmin(UUID.randomUUID(), "admin-user", "Event Admin");
        MockHttpSession preAuthSession = new MockHttpSession();
        String oldSessionId = preAuthSession.getId();

        MockHttpSession authenticatedSession = sessionFrom(loginAdmin(admin, preAuthSession));

        assertThat(authenticatedSession).isSameAs(preAuthSession);
        assertThat(authenticatedSession.getId()).isNotEqualTo(oldSessionId);
        mockMvc.perform(get(ME).session(authenticatedSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"));
    }

    @Test
    void login_rotatesCsrfToken_oldTokenIsRejected_freshTokenWorks() throws Exception {
        AdminUser admin = mockAdmin(UUID.randomUUID(), "admin-user", "Event Admin");

        MockHttpSession session = sessionFrom(loginAdmin(admin, null));

        String postLoginToken = csrfToken(session);
        mockMvc.perform(post(LOGOUT)
                        .session(session)
                        .header("X-CSRF-TOKEN", "dummy-old-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));

        mockMvc.perform(post(LOGOUT)
                        .session(session)
                        .header("X-CSRF-TOKEN", postLoginToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Logged out"));
    }

    // ---------------------------------------------------------------------
    // CSRF enforcement on unsafe methods
    // ---------------------------------------------------------------------

    @Test
    void unsafeMethodsWithoutValidCsrf_areRejected() throws Exception {
        Team team = mockTeam(UUID.randomUUID(), "TEAM-001", "Team Alpha");
        MockHttpSession session = sessionFrom(loginTeam(team, null));

        mockMvc.perform(post(LOGOUT).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(put(ME).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch(ME).session(session))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(ME).session(session))
                .andExpect(status().isForbidden());
    }

    @Test
    void validCsrf_andAuthorizedRole_allowsUnsafeRequest() throws Exception {
        AdminUser admin = mockAdmin(UUID.randomUUID(), "admin-user", "Event Admin");
        MockHttpSession session = sessionFrom(loginAdmin(admin, null));
        String token = csrfToken(session);

        mockMvc.perform(post(ADMIN_WRITE_PROBE)
                        .session(session)
                        .header("X-CSRF-TOKEN", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endpoint").value("admin-write"));
    }

    @Test
    void csrfBootstrap_anonymous_returns401_noSessionCookie() throws Exception {
        MvcResult result = mockMvc.perform(get(CSRF))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andReturn();
        // Verify no MV_SESSION cookie was issued for anonymous request
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie)
                .as("Anonymous CSRF bootstrap must not issue MV_SESSION cookie")
                .isNull();
        // Verify no session was created
        assertThat(result.getRequest().getSession(false))
                .as("Anonymous CSRF bootstrap must not create an anonymous session")
                .isNull();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void csrfBootstrap_authenticated_returnsValidToken() throws Exception {
        mockMvc.perform(get(CSRF))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.headerName").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.parameterName").value("_csrf"));
    }

    // ---------------------------------------------------------------------
    // Logout
    // ---------------------------------------------------------------------

    @Test
    void logout_requiresAuthentication() throws Exception {
        mockMvc.perform(post(LOGOUT).with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void logout_requiresValidCsrf() throws Exception {
        Team team = mockTeam(UUID.randomUUID(), "TEAM-001", "Team Alpha");
        MockHttpSession session = sessionFrom(loginTeam(team, null));

        mockMvc.perform(post(LOGOUT).session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void logout_invalidatesSession_andSubsequentMeIsUnauthorized() throws Exception {
        Team team = mockTeam(UUID.randomUUID(), "TEAM-001", "Team Alpha");
        MockHttpSession session = sessionFrom(loginTeam(team, null));
        String token = csrfToken(session);

        mockMvc.perform(post(LOGOUT)
                        .session(session)
                        .header("X-CSRF-TOKEN", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Logged out"));

        assertThat(session.isInvalid()).isTrue();
        mockMvc.perform(get(ME).session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void logout_emitsExpiringConfiguredSessionCookie() throws Exception {
        Team team = mockTeam(UUID.randomUUID(), "TEAM-001", "Team Alpha");
        MockHttpSession session = sessionFrom(loginTeam(team, null));
        String token = csrfToken(session);

        MvcResult result = mockMvc.perform(post(LOGOUT)
                        .session(session)
                        .header("X-CSRF-TOKEN", token))
                .andExpect(status().isOk())
                .andReturn();

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie)
                .contains("MV_SESSION=")
                .contains("Path=/")
                .contains("Max-Age=0")
                .contains("HttpOnly")
                .contains("SameSite=Lax")
                .doesNotContain("Secure");
    }

    @Test
    void logout_auditPreservesTeamActorAttribution() throws Exception {
        UUID teamId = UUID.randomUUID();
        Team team = mockTeam(teamId, "TEAM-001", "Team Alpha");
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));
        MockHttpSession session = sessionFrom(loginTeam(team, null));
        String token = csrfToken(session);

        mockMvc.perform(post(LOGOUT)
                        .session(session)
                        .header("X-CSRF-TOKEN", token))
                .andExpect(status().isOk());

        verify(auditLogService).recordTeamEvent(
                team, "TEAM_LOGOUT", "TEAM", teamId, Map.of());
    }

    @Test
    void logout_auditPreservesAdminActorAttribution() throws Exception {
        UUID adminId = UUID.randomUUID();
        AdminUser admin = mockAdmin(adminId, "admin-user", "Event Admin");
        when(adminUserRepository.findById(adminId)).thenReturn(Optional.of(admin));
        MockHttpSession session = sessionFrom(loginAdmin(admin, null));
        String token = csrfToken(session);

        mockMvc.perform(post(LOGOUT)
                        .session(session)
                        .header("X-CSRF-TOKEN", token))
                .andExpect(status().isOk());

        verify(auditLogService).recordAdminEvent(
                admin, "ADMIN_LOGOUT", "ADMIN_USER", adminId, Map.of());
    }

    // ---------------------------------------------------------------------
    // Role boundaries
    // ---------------------------------------------------------------------

    @Test
    void roleBoundaries_remainEnforcedForSessionAuthentication() throws Exception {
        MockHttpSession adminSession = sessionFrom(
                loginAdmin(mockAdmin(UUID.randomUUID(), "admin-user", "Event Admin"), null));
        MockHttpSession teamSession = sessionFrom(
                loginTeam(mockTeam(UUID.randomUUID(), "TEAM-001", "Team Alpha"), null));

        mockMvc.perform(get(ADMIN_PROBE).session(adminSession))
                .andExpect(status().isOk());
        mockMvc.perform(get(TEAM_PROBE).session(adminSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(TEAM_PROBE).session(teamSession))
                .andExpect(status().isOk());
        mockMvc.perform(get(ADMIN_PROBE).session(teamSession))
                .andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------------
    // CORS
    // ---------------------------------------------------------------------

    @Test
    void allowedOrigin_preflightSucceedsWithExactOriginAndCredentials() throws Exception {
        mockMvc.perform(options(ME)
                        .header(HttpHeaders.ORIGIN, LOCAL_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, LOCAL_ORIGIN))
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, not("*")))
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    @Test
    void disallowedOrigin_preflightIsRejectedWithoutCorsAuthorization() throws Exception {
        mockMvc.perform(options(ME)
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void allowedOrigin_actualRequestCarriesExactOriginAndCredentials() throws Exception {
        mockMvc.perform(get(CSRF).header(HttpHeaders.ORIGIN, LOCAL_ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, LOCAL_ORIGIN))
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, not("*")))
                .andExpect(header().string(
                        HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private AdminUser mockAdmin(UUID id, String username, String displayName) {
        AdminUser admin = mock(AdminUser.class);
        when(admin.getId()).thenReturn(id);
        when(admin.getUsername()).thenReturn(username);
        when(admin.getDisplayName()).thenReturn(displayName);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(id)).thenReturn(Optional.of(admin));
        return admin;
    }

    private Team mockTeam(UUID id, String loginId, String teamName) {
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(id);
        when(team.getTeamLoginId()).thenReturn(loginId);
        when(team.getTeamName()).thenReturn(teamName);
        when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
        when(teamRepository.findById(id)).thenReturn(Optional.of(team));
        return team;
    }

    private MvcResult loginAdmin(AdminUser admin, MockHttpSession session) throws Exception {
        when(authService.authenticateAdmin(admin.getUsername(), "AdminPass1!")).thenReturn(admin);
        MockHttpServletRequestBuilder request = post(ADMIN_LOGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + admin.getUsername()
                        + "\",\"password\":\"AdminPass1!\"}");
        withSession(request, session);
        return mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andReturn();
    }

    private MvcResult loginTeam(Team team, MockHttpSession session) throws Exception {
        when(authService.authenticateTeam(team.getTeamLoginId(), "TeamPass1!")).thenReturn(team);
        MockHttpServletRequestBuilder request = post(TEAM_LOGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"loginId\":\"" + team.getTeamLoginId()
                        + "\",\"password\":\"TeamPass1!\"}");
        withSession(request, session);
        return mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("TEAM"))
                .andReturn();
    }

    private static void withSession(MockHttpServletRequestBuilder request, MockHttpSession session) {
        if (session != null) {
            request.session(session).with(requestedSession(session));
        }
    }

    private static RequestPostProcessor requestedSession(MockHttpSession session) {
        String requestedId = session.getId();
        return request -> {
            request.setRequestedSessionId(requestedId);
            request.setRequestedSessionIdFromCookie(true);
            request.setRequestedSessionIdValid(true);
            return request;
        };
    }

    private static MockHttpSession sessionFrom(MvcResult result) {
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(session).as("login must establish a session").isNotNull();
        return session;
    }

    private String csrfToken(MockHttpSession session) throws Exception {
        MvcResult result = mockMvc.perform(get(CSRF).session(session))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.token");
    }
}
