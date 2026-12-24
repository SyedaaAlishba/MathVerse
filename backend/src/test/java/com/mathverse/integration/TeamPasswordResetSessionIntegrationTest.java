package com.mathverse.integration;

import com.jayway.jsonpath.JsonPath;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.auth.AuthSessionService;
import com.mathverse.auth.TeamSessionRegistry;
import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real session + database integration for Admin team-password-reset session
 * invalidation: only the reset team's authenticated sessions are invalidated;
 * Admin and other-team sessions remain valid; failed resets invalidate nothing;
 * the team can re-authenticate with the newly assigned password.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class TeamPasswordResetSessionIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String ADMIN_LOGIN = "/api/v1/auth/admin/login";
    private static final String TEAM_LOGIN = "/api/v1/auth/team/login";
    private static final String CSRF = "/api/v1/auth/csrf";
    private static final String ME = "/api/v1/auth/me";
    private static final String TEAM_STATE = "/api/v1/team/state";
    private static final String PASSWORD_RESET = "/api/v1/admin/teams/%s/password-reset";
    private static final String XSRF_HEADER = "X-CSRF-TOKEN";
    private static final String SESSION_COOKIE_NAME = "MV_SESSION";

    private static final String ORIGINAL_PASSWORD = "OriginalPass1!";
    private static final String NEW_PASSWORD = "ResetPass2!";

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired @Qualifier("springSecurityFilterChain") private Filter springSecurityFilterChain;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private AuthSessionService authSessionService;
    @Autowired private TeamSessionRegistry teamSessionRegistry;

    private MockMvc mockMvc;
    private final List<MockHttpSession> trackedSessions = new ArrayList<>();

    private UUID teamAId;
    private UUID teamBId;
    private String teamALoginId;
    private String teamBLoginId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(springSecurityFilterChain)
                .build();
        SecurityContextHolder.clearContext();

        teamAId = UUID.randomUUID();
        teamBId = UUID.randomUUID();
        teamALoginId = uniqueLogin("pwd-reset-a");
        teamBLoginId = uniqueLogin("pwd-reset-b");
        insertActiveTeam(teamAId, teamALoginId);
        insertActiveTeam(teamBId, teamBLoginId);
    }

    @AfterEach
    void cleanUp() {
        for (MockHttpSession session : trackedSessions) {
            teamSessionRegistry.deregisterSession(session);
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // already invalidated
            }
        }
        trackedSessions.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void successfulAdminPasswordReset_invalidatesOnlyResetTeamsSessions_andNewPasswordWorks() throws Exception {
        MockHttpSession adminSession = adminSession();
        String adminCsrf = csrfToken(adminSession);

        MockHttpSession teamASessionOne = teamSession(teamALoginId, ORIGINAL_PASSWORD);
        MockHttpSession teamASessionTwo = teamSession(teamALoginId, ORIGINAL_PASSWORD);
        MockHttpSession teamBSession = teamSession(teamBLoginId, ORIGINAL_PASSWORD);
        String oldSessionCookieValue = teamASessionOne.getId();

        perform(get(ME).session(teamASessionOne)).andExpect(status().isOk());
        perform(get(ME).session(teamASessionTwo)).andExpect(status().isOk());
        perform(get(ME).session(teamBSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(teamBId.toString()));
        perform(get(ME).session(adminSession)).andExpect(status().isOk());

        // Successful Admin reset.
        perform(post(PASSWORD_RESET.formatted(teamAId))
                        .session(adminSession)
                        .header(XSRF_HEADER, adminCsrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"newTemporaryPassword":"%s","reason":"Session invalidation test"}
                                """.formatted(NEW_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(teamAId.toString()))
                .andExpect(jsonPath("$.status").value("PASSWORD_RESET"));

        // Old team session rejected on protected Team endpoints even though the
        // client still holds the session cookie; every session for that team is invalidated.
        assertThat(teamASessionOne.isInvalid()).isTrue();
        assertThat(teamASessionTwo.isInvalid()).isTrue();
        perform(get(TEAM_STATE).session(teamASessionOne))
                .andExpect(status().is4xxClientError());
        perform(get(TEAM_STATE).session(teamASessionTwo))
                .andExpect(status().is4xxClientError());
        perform(get(TEAM_STATE).cookie(new Cookie(SESSION_COOKIE_NAME, oldSessionCookieValue)))
                .andExpect(status().is4xxClientError());

        // Admin session remains valid.
        assertThat(adminSession.isInvalid()).isFalse();
        perform(get(ME).session(adminSession)).andExpect(status().isOk());
        // Other teams' sessions remain valid.
        assertThat(teamBSession.isInvalid()).isFalse();
        perform(get(ME).session(teamBSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(teamBId.toString()));

        // Team must authenticate again with the newly assigned password.
        MockHttpSession reAuthenticatedSession = teamSession(teamALoginId, NEW_PASSWORD);
        perform(get(ME).session(reAuthenticatedSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(teamAId.toString()));
    }

    @Test
    void oldPasswordNoLongerAuthenticates_andOnlyNewPasswordWorks() throws Exception {
        MockHttpSession adminSession = adminSession();
        String adminCsrf = csrfToken(adminSession);
        teamSession(teamALoginId, ORIGINAL_PASSWORD); // existing session created with old password

        perform(post(PASSWORD_RESET.formatted(teamAId))
                        .session(adminSession)
                        .header(XSRF_HEADER, adminCsrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"newTemporaryPassword":"%s","reason":"Rotate password"}
                                """.formatted(NEW_PASSWORD)))
                .andExpect(status().isOk());

        perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(teamLoginJson(teamALoginId, ORIGINAL_PASSWORD)))
                .andExpect(status().isUnauthorized());
        perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(teamLoginJson(teamALoginId, NEW_PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void failedPasswordReset_blankReason_doesNotInvalidateAnySessions() throws Exception {
        MockHttpSession adminSession = adminSession();
        String adminCsrf = csrfToken(adminSession);
        MockHttpSession teamASession = teamSession(teamALoginId, ORIGINAL_PASSWORD);
        MockHttpSession teamBSession = teamSession(teamBLoginId, ORIGINAL_PASSWORD);

        perform(get(ME).session(teamASession)).andExpect(status().isOk());
        perform(get(ME).session(teamBSession)).andExpect(status().isOk());

        perform(post(PASSWORD_RESET.formatted(teamAId))
                        .session(adminSession)
                        .header(XSRF_HEADER, adminCsrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"newTemporaryPassword":"%s","reason":" "}
                                """.formatted(NEW_PASSWORD)))
                .andExpect(status().isBadRequest());

        assertThat(teamASession.isInvalid()).isFalse();
        assertThat(teamBSession.isInvalid()).isFalse();
        assertThat(adminSession.isInvalid()).isFalse();
        perform(get(ME).session(teamASession)).andExpect(status().isOk());
        perform(get(ME).session(teamBSession)).andExpect(status().isOk());
        perform(get(ME).session(adminSession)).andExpect(status().isOk());

        perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(teamLoginJson(teamALoginId, ORIGINAL_PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    void failedPasswordReset_unknownTeam_doesNotInvalidateAnySessions() throws Exception {
        MockHttpSession adminSession = adminSession();
        String adminCsrf = csrfToken(adminSession);
        MockHttpSession teamSession = teamSession(teamALoginId, ORIGINAL_PASSWORD);

        perform(post(PASSWORD_RESET.formatted(UUID.randomUUID()))
                        .session(adminSession)
                        .header(XSRF_HEADER, adminCsrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"newTemporaryPassword":"%s","reason":"Unknown team"}
                                """.formatted(NEW_PASSWORD)))
                .andExpect(status().isNotFound());

        assertThat(teamSession.isInvalid()).isFalse();
        perform(get(ME).session(teamSession)).andExpect(status().isOk());
        perform(get(ME).session(adminSession)).andExpect(status().isOk());
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        SecurityContextHolder.clearContext();
        return mockMvc.perform(request);
    }

    private MockHttpSession adminSession() {
        ensureSeededAdmin();
        AdminUser admin = adminUserRepository.findAll().stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("an existing Admin fixture is required"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", ADMIN_LOGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();
        authSessionService.establishSession(
                request,
                response,
                new AuthPrincipal(
                        admin.getId(),
                        admin.getUsername() == null ? "admin" : admin.getUsername(),
                        admin.getDisplayName() == null ? "Admin" : admin.getDisplayName(),
                        AuthPrincipal.Role.ADMIN));
        MockHttpSession session = (MockHttpSession) request.getSession(false);
        assertThat(session).isNotNull();
        trackedSessions.add(session);
        SecurityContextHolder.clearContext();
        return session;
    }

    private MockHttpSession teamSession(String loginId, String rawPassword) throws Exception {
        MvcResult loginResult = perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(teamLoginJson(loginId, rawPassword)))
                .andExpect(status().isOk())
                .andReturn();
        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
        assertThat(session).isNotNull();
        trackedSessions.add(session);
        return session;
    }

    private String csrfToken(MockHttpSession session) throws Exception {
        MvcResult result = perform(get(CSRF).session(session))
                .andExpect(status().isOk())
                .andReturn();
        String token = JsonPath.read(result.getResponse().getContentAsString(), "$.token");
        assertThat(token).isNotBlank();
        return token;
    }

    private void insertActiveTeam(UUID id, String loginId) {
        jdbcTemplate.update(
                """
                        INSERT INTO teams
                            (id, team_login_id, team_name, registration_reference,
                             password_hash, status, created_at, updated_at)
                        VALUES (?, ?, ?, NULL, ?, 'ACTIVE', now(), now())
                        """,
                id, loginId, "Password Reset Session Test", passwordEncoder.encode(ORIGINAL_PASSWORD));
    }

    private static String uniqueLogin(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    private static String teamLoginJson(String loginId, String rawPassword) {
        return "{\"loginId\":\"" + loginId + "\",\"password\":\"" + rawPassword + "\"}";
    }

    private void ensureSeededAdmin() {
        List<AdminUser> admins = adminUserRepository.findAll();
        if (admins.isEmpty()) {
            jdbcTemplate.update("""
                    INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                    VALUES (?::uuid, ?, ?, ?, 'ACTIVE', now(), now())
                    """, UUID.randomUUID(), "test-seeded-admin", "$2a$10$integrationtestdummyhash",
                    "Test Seeded Admin");
        }
    }
}
