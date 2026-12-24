package com.mathverse.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.admin.AdminUser;
import com.mathverse.auth.AuthService;
import com.mathverse.auth.AuthSessionService;
import com.mathverse.team.Team;
import com.mathverse.leaderboard.LeaderboardService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 2 authentication endpoint tests: HTTP contract, validation, generic error
 * behavior, role assignment, and the exact scope of the Phase 2 SecurityConfig change
 * (POST-only anonymous access and POST-only CSRF exemption for the two login paths).
 *
 * <p>The real {@link SecurityConfig} is active in this slice; only {@link AuthService}
 * is mocked so no database is required.
 */
@WebMvcTest(excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class AuthLoginSecurityTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;
    @MockitoBean com.mathverse.results.AdminResultsService adminResultsService;
    @MockitoBean com.mathverse.question.QuestionImportService questionImportService;
    @MockitoBean
    private com.mathverse.question.SuperOverQuestionImportService superOverQuestionImportService;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.mathverse.admin.AdminService adminService;


    private static final String ADMIN_LOGIN = "/api/v1/auth/admin/login";
    private static final String TEAM_LOGIN = "/api/v1/auth/team/login";
    private static final String GENERIC_ERROR_MESSAGE = "Invalid credentials";

    @Autowired
    private MockMvc mockMvc;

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
    // Valid credentials -> 200 (service mocked; mapping + contract verified)
    // ---------------------------------------------------------------------

    @Test
    void adminLogin_validCredentials_returns200WithRoleAdminAndNoHash() throws Exception {
        UUID adminId = UUID.randomUUID();
        String storedHash = "$2a$10$NEVERMUSTAPPEAR0000000000000000000000000000000000000";
        AdminUser admin = mock(AdminUser.class);
        when(admin.getId()).thenReturn(adminId);
        when(admin.getUsername()).thenReturn("admin-user");
        when(admin.getDisplayName()).thenReturn("Event Admin");
        when(admin.getPasswordHash()).thenReturn(storedHash);
        when(authService.authenticateAdmin("admin-user", "AdminPass1!")).thenReturn(admin);

        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin-user\",\"password\":\"AdminPass1!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(adminId.toString()))
                .andExpect(jsonPath("$.username").value("admin-user"))
                .andExpect(jsonPath("$.displayName").value("Event Admin"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(content().string(not(containsString(storedHash))));
    }

    @Test
    void teamLogin_validCredentials_returns200WithRoleTeamAndNoHash() throws Exception {
        UUID teamId = UUID.randomUUID();
        String storedHash = "$2a$10$NEVERMUSTAPPEAR0000000000000000000000000000000000001";
        Team team = mock(Team.class);
        when(team.getId()).thenReturn(teamId);
        when(team.getTeamLoginId()).thenReturn("TEAM-001");
        when(team.getTeamName()).thenReturn("Team Alpha");
        when(team.getPasswordHash()).thenReturn(storedHash);
        when(authService.authenticateTeam("TEAM-001", "TeamPass1!")).thenReturn(team);

        mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"TEAM-001\",\"password\":\"TeamPass1!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(teamId.toString()))
                .andExpect(jsonPath("$.loginId").value("TEAM-001"))
                .andExpect(jsonPath("$.teamName").value("Team Alpha"))
                .andExpect(jsonPath("$.role").value("TEAM"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(content().string(not(containsString(storedHash))));
    }

    // ---------------------------------------------------------------------
    // Invalid credentials -> one generic 401 body for every cause
    // ---------------------------------------------------------------------

    @Test
    void adminLogin_invalidCredentials_returns401WithGenericBody() throws Exception {
        when(authService.authenticateAdmin("ghost-admin", "wrong-pass"))
                .thenThrow(new BadCredentialsException(GENERIC_ERROR_MESSAGE));

        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ghost-admin\",\"password\":\"wrong-pass\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value(GENERIC_ERROR_MESSAGE))
                .andExpect(jsonPath("$.path").value(ADMIN_LOGIN))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("ghost-admin"))));
    }

    @Test
    void teamLogin_rateLimitExceeded_returns429WithUnifiedSafeBody() throws Exception {
        when(authService.authenticateTeam("TEAM-001", "WrongPassword1!"))
                .thenThrow(new com.mathverse.common.RateLimitExceededException(
                        "TEAM-001 WrongPassword1! SQL password answer key"));

        mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"TEAM-001\",\"password\":\"WrongPassword1!\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.code").value("RATE_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.message").value("Rate limit exceeded"))
                .andExpect(jsonPath("$.path").value(TEAM_LOGIN))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(content().string(not(containsString("TEAM-001"))))
                .andExpect(content().string(not(containsString("WrongPassword1!"))))
                .andExpect(content().string(not(containsString("SQL"))))
                .andExpect(content().string(not(containsString("answer key"))))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void teamLogin_invalidCredentials_returns401WithGenericBody() throws Exception {
        when(authService.authenticateTeam("ghost-team", "wrong-pass"))
                .thenThrow(new BadCredentialsException(GENERIC_ERROR_MESSAGE));

        mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"ghost-team\",\"password\":\"wrong-pass\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value(GENERIC_ERROR_MESSAGE))
                .andExpect(jsonPath("$.path").value(TEAM_LOGIN))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("ghost-team"))));
    }

    @Test
    void invalidCredentialResponses_areIdenticalAcrossDifferentUsernames() throws Exception {
        when(authService.authenticateAdmin(eq("user-one"), anyString()))
                .thenThrow(new BadCredentialsException(GENERIC_ERROR_MESSAGE));
        when(authService.authenticateAdmin(eq("user-two"), anyString()))
                .thenThrow(new BadCredentialsException(GENERIC_ERROR_MESSAGE));

        String first = performAdminLoginExpecting401("user-one");
        String second = performAdminLoginExpecting401("user-two");

        ObjectMapper mapper = new ObjectMapper();
        Map<String, Object> firstBody = mapper.readValue(first, new TypeReference<>() {
        });
        Map<String, Object> secondBody = mapper.readValue(second, new TypeReference<>() {
        });
        // timestamp is the only field allowed to differ between two responses.
        firstBody.remove("timestamp");
        secondBody.remove("timestamp");

        assertThat(firstBody).isEqualTo(secondBody);
        assertThat(first).doesNotContain("user-one").doesNotContain("user-two");
        assertThat(second).doesNotContain("user-one").doesNotContain("user-two");
    }

    // ---------------------------------------------------------------------
    // Invalid or missing request fields -> 400 INVALID_REQUEST
    // ---------------------------------------------------------------------

    @Test
    void adminLogin_missingUsername_returns400WithoutInvokingAuthService() throws Exception {
        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"AdminPass1!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.path").value(ADMIN_LOGIN))
                .andExpect(jsonPath("$.details[0].field").value("username"))
                .andExpect(jsonPath("$.details[0].message").isNotEmpty());

        verify(authService, never()).authenticateAdmin(any(), any());
    }

    @Test
    void adminLogin_blankPassword_returns400WithFieldDetail() throws Exception {
        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin-user\",\"password\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.details[0].field").value("password"))
                .andExpect(jsonPath("$.details[0].message").isNotEmpty());

        verify(authService, never()).authenticateAdmin(any(), any());
    }

    @Test
    void teamLogin_missingLoginId_returns400WithFieldDetail() throws Exception {
        mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"TeamPass1!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.path").value(TEAM_LOGIN))
                .andExpect(jsonPath("$.details[0].field").value("loginId"))
                .andExpect(jsonPath("$.details[0].message").isNotEmpty());

        verify(authService, never()).authenticateTeam(any(), any());
    }

    @Test
    void teamLogin_missingPassword_returns400WithFieldDetail() throws Exception {
        mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"TEAM-001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.details[0].field").value("password"))
                .andExpect(jsonPath("$.details[0].message").isNotEmpty());

        verify(authService, never()).authenticateTeam(any(), any());
    }

    @Test
    void adminLogin_malformedJson_returns400InvalidRequest() throws Exception {
        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-valid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void adminLogin_emptyBody_returns400InvalidRequest() throws Exception {
        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.details").isEmpty());
    }

    @Test
    void adminLogin_usernameOverMaxSize_returns400WithFieldDetail() throws Exception {
        String oversizedUsername = "a".repeat(101);
        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + oversizedUsername + "\",\"password\":\"AdminPass1!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.details[0].field").value("username"))
                .andExpect(jsonPath("$.details[0].message").isNotEmpty());

        verify(authService, never()).authenticateAdmin(any(), any());
    }

    // ---------------------------------------------------------------------
    // No unintended access: CSRF bootstrap is public; /me and logout are not
    // ---------------------------------------------------------------------

    @Test
    void getAuthMe_returns401ForAnonymous() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.message").value("Authentication required"));
    }

    @Test
    void getAuthCsrf_returns401ForAnonymous() throws Exception {
        mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.message").value("Authentication required"));
    }

    @Test
    void postLogout_withCsrfToken_returns401ForAnonymous() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout").with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void getAdminLogin_returns401_anonymousAccessIsPostOnly() throws Exception {
        mockMvc.perform(get(ADMIN_LOGIN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void putAdminLogin_withCsrfToken_returns401_anonymousAccessIsPostOnly() throws Exception {
        mockMvc.perform(put(ADMIN_LOGIN).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin-user\",\"password\":\"AdminPass1!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void postProtectedPath_withoutCsrfToken_returns403_csrfStillEnforced() throws Exception {
        mockMvc.perform(post("/api/v1/teams")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"anything\":true}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("Access denied"));
    }

    private String performAdminLoginExpecting401(String username) throws Exception {
        MvcResult result = mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"irrelevant\"}"))
                .andExpect(status().isUnauthorized())
                .andReturn();
        return result.getResponse().getContentAsString();
    }
}
