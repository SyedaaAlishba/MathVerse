package com.mathverse.security;

import com.mathverse.MathVerseApplication;
import com.mathverse.auth.AuthService;
import com.mathverse.auth.AuthSessionService;
import com.mathverse.leaderboard.LeaderboardService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 1 security verification.
 *
 * <p>Covers deny-by-default routing, REST 401/403 responses, ROLE_ADMIN/ROLE_TEAM
 * isolation, CSRF enforcement, and absence of the Boot-generated default
 * {@code UserDetailsService}. The endpoints used below are test-only controllers
 * declared inside this class; no production authentication endpoints are introduced.
 */
@WebMvcTest(excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import({SecurityConfig.class,
        SecurityConfigTest.AdminTestController.class,
        SecurityConfigTest.TeamTestController.class})
@ActiveProfiles("test")
class SecurityConfigTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;
    @MockitoBean com.mathverse.results.AdminResultsService adminResultsService;
    @MockitoBean com.mathverse.question.QuestionImportService questionImportService;
    @MockitoBean
    private com.mathverse.question.SuperOverQuestionImportService superOverQuestionImportService;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.mathverse.admin.AdminService adminService;


    private static final String ADMIN_ENDPOINT = "/phase1-test/admin-only";
    private static final String TEAM_ENDPOINT = "/phase1-test/team-only";
    private static final String ADMIN_WRITE_ENDPOINT = "/phase1-test/admin-write";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext applicationContext;

    // Supplies the dependency of AuthController (scanned into this slice because it is
    // the first production @RestController). Inert here: no test below calls it.
    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private AuthSessionService authSessionService;

    // Supplies dependencies of the production @RestControllers (TeamController,
    // CompetitionController, RoundController) that are scanned into this @WebMvcTest slice.
    @MockitoBean
    private com.mathverse.admin.AdminUserRepository adminUserRepository;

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
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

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

    // ---------------------------------------------------------------------
    // Test-only endpoints (registered in this test slice only)
    // ---------------------------------------------------------------------

    @RestController
    static class AdminTestController {

        @GetMapping(ADMIN_ENDPOINT)
        @PreAuthorize("hasRole('ADMIN')")
        public Map<String, String> adminOnly() {
            return Map.of("endpoint", "admin-only", "access", "granted");
        }

        @PostMapping(ADMIN_WRITE_ENDPOINT)
        @PreAuthorize("hasRole('ADMIN')")
        public Map<String, String> adminWrite() {
            return Map.of("endpoint", "admin-write", "access", "granted");
        }
    }

    @RestController
    static class TeamTestController {

        @GetMapping(TEAM_ENDPOINT)
        @PreAuthorize("hasRole('TEAM')")
        public Map<String, String> teamOnly() {
            return Map.of("endpoint", "team-only", "access", "granted");
        }
    }

    // ---------------------------------------------------------------------
    // Anonymous access -> 401
    // ---------------------------------------------------------------------

    @Test
    void anonymousRequest_onAdminEndpoint_returns401WithSafeJsonBody() throws Exception {
        mockMvc.perform(get(ADMIN_ENDPOINT))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.message").value("Authentication required"))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void anonymousRequest_onUnknownPath_isDeniedWith401() throws Exception {
        mockMvc.perform(get("/phase1-test/no-such-path"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    // ---------------------------------------------------------------------
    // Role-allowed access -> 200
    // ---------------------------------------------------------------------

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminRole_onAdminEndpoint_isAllowed() throws Exception {
        mockMvc.perform(get(ADMIN_ENDPOINT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endpoint").value("admin-only"))
                .andExpect(jsonPath("$.access").value("granted"));
    }

    @Test
    @WithMockUser(roles = "TEAM")
    void teamRole_onTeamEndpoint_isAllowed() throws Exception {
        mockMvc.perform(get(TEAM_ENDPOINT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endpoint").value("team-only"))
                .andExpect(jsonPath("$.access").value("granted"));
    }

    // ---------------------------------------------------------------------
    // Cross-role access -> 403
    // ---------------------------------------------------------------------

    @Test
    @WithMockUser(roles = "TEAM")
    void teamRole_onAdminEndpoint_returns403WithSafeJsonBody() throws Exception {
        mockMvc.perform(get(ADMIN_ENDPOINT))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("Access denied"))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminRole_onTeamEndpoint_returns403() throws Exception {
        mockMvc.perform(get(TEAM_ENDPOINT))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "GUEST")
    void guestRole_onAdminEndpoint_returns403() throws Exception {
        mockMvc.perform(get(ADMIN_ENDPOINT))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void cors_disallowedOrigin_returnsUnifiedApiError_withoutBroadeningCors() throws Exception {
        mockMvc.perform(get(ADMIN_ENDPOINT)
                        .header("Origin", "http://evil.example"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("Access denied"))
                .andExpect(jsonPath("$.path").value(ADMIN_ENDPOINT))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.details").isArray())
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(content().string(not(containsString("Invalid CORS request"))))
                .andExpect(content().string(not(containsString("http://evil.example"))));
    }

    // ---------------------------------------------------------------------
    // No Boot-generated default user details
    // ---------------------------------------------------------------------

    @Test
    void applicationClass_excludesUserDetailsServiceAutoConfiguration() {
        SpringBootApplication applicationAnnotation =
                MathVerseApplication.class.getAnnotation(SpringBootApplication.class);

        assertThat(applicationAnnotation).isNotNull();
        assertThat(applicationAnnotation.exclude()).contains(UserDetailsServiceAutoConfiguration.class);
    }

    @Test
    void context_providesNoDefaultUserDetailsServiceOrAuthenticationProvider() {
        assertThat(applicationContext.getBeansOfType(UserDetailsService.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(InMemoryUserDetailsManager.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(AuthenticationProvider.class)).isEmpty();
    }

    // ---------------------------------------------------------------------
    // CSRF remains enabled
    // ---------------------------------------------------------------------

    @Test
    @WithMockUser(roles = "ADMIN")
    void csrf_missingTokenOnUnsafeRequest_returns403AndHandlerIsNotExecuted() throws Exception {
        mockMvc.perform(post(ADMIN_WRITE_ENDPOINT))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.endpoint").doesNotExist())
                .andExpect(jsonPath("$.access").doesNotExist())
                .andExpect(content().string(not(containsString("\"access\":\"granted\""))));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void csrf_validTokenOnUnsafeRequest_isAllowed() throws Exception {
        mockMvc.perform(post(ADMIN_WRITE_ENDPOINT).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endpoint").value("admin-write"))
                .andExpect(jsonPath("$.access").value("granted"));
    }
}
