package com.mathverse.integration;

import com.jayway.jsonpath.JsonPath;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLog;
import com.mathverse.audit.AuditLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 2 end-to-end login tests against the real {@code AuthService}, BCrypt, and the
 * test database (gated on {@code TEST_DB_PASSWORD} like the other integration tests).
 *
 * <p>Approved boundaries honored here:
 * <ul>
 *   <li><strong>D7 (option A):</strong> {@code admin_users} is only ever READ. The single
 *       Admin account is never inserted, updated, deleted, or temporarily modified — a
 *       wrong-password attempt must leave its row byte-for-byte untouched, asserted
 *       before and after every test.</li>
 *   <li><strong>One-admin safeguard:</strong> exactly one seeded ACTIVE Admin is asserted
 *       before and after each test.</li>
 *   <li><strong>Isolated fixtures:</strong> two marker teams (ACTIVE / INACTIVE) are
 *       upserted in place and intentionally persist across runs. They are never deleted:
 *       {@code audit_logs.actor_team_id} has an {@code ON DELETE}-less FK to {@code teams}
 *       (V10) and {@code audit_logs} rows are immutable (V12 BEFORE UPDATE OR DELETE
 *       triggers), so deletion is impossible by design. Stable marker rows mean no growth
 *       and no interference with other tests.</li>
 *   <li><strong>Phase 3 session lifecycle:</strong> a 200 login establishes an
 *       application session, {@code /me} returns safe identity, and logout requires
 *       authentication plus a valid CSRF token. MockMvc still cannot prove real
 *       servlet-container cookie emission or browser SameSite behavior.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class AuthLoginIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String ADMIN_LOGIN = "/api/v1/auth/admin/login";
    private static final String TEAM_LOGIN = "/api/v1/auth/team/login";
    private static final String MARKER_PREFIX = "Phase2AuthIntegrationTest::";
    private static final String ACTIVE_LOGIN_ID = MARKER_PREFIX + "active-team";
    private static final String INACTIVE_LOGIN_ID = MARKER_PREFIX + "inactive-team";
    private static final String ACTIVE_TEAM_NAME = "Phase2 Active Fixture";
    private static final String TEAM_PASSWORD = "Phase2IntegrationPass1!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private AuditLogService auditLogService;

    private UUID activeTeamId;
    private String adminUsername;
    private String adminPasswordHashBefore;

    @BeforeEach
    void setUpFixtures() {
        upsertFixtureTeam(ACTIVE_LOGIN_ID, ACTIVE_TEAM_NAME, "ACTIVE");
        upsertFixtureTeam(INACTIVE_LOGIN_ID, "Phase2 Inactive Fixture", "INACTIVE");
        activeTeamId = jdbcTemplate.queryForObject(
                "SELECT id FROM teams WHERE team_login_id = ?", UUID.class, ACTIVE_LOGIN_ID);

        ensureSeededAdmin();
        List<AdminUser> admins = adminUserRepository.findAll();
        assertThat(admins)
                .as("Exactly one seeded Admin must exist before the test (one-admin safeguard)")
                .hasSize(1);
        adminUsername = admins.get(0).getUsername();
        adminPasswordHashBefore = admins.get(0).getPasswordHash();
    }

    @AfterEach
    void verifyAdminAccountUntouched() {
        if (adminPasswordHashBefore == null) {
            return; // @BeforeEach failed; do not mask that failure with a second one.
        }
        List<AdminUser> admins = adminUserRepository.findAll();
        assertThat(admins)
                .as("The single Admin row must still exist (no inserts, no deletes)")
                .hasSize(1);
        assertThat(admins.get(0).getStatus())
                .as("The single Admin must remain ACTIVE")
                .isEqualTo(AdminUserStatus.ACTIVE);
        assertThat(admins.get(0).getPasswordHash())
                .as("Login attempts must never modify the Admin password hash (approved D7)")
                .isEqualTo(adminPasswordHashBefore);
    }

    @Test
    void teamLogin_validCredentials_returns200IdentityAndEstablishesSession() throws Exception {
        MvcResult loginResult = mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(teamLoginJson(ACTIVE_LOGIN_ID, TEAM_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.teamId").value(activeTeamId.toString()))
                .andExpect(jsonPath("$.loginId").value(ACTIVE_LOGIN_ID))
                .andExpect(jsonPath("$.teamName").value(ACTIVE_TEAM_NAME))
                .andExpect(jsonPath("$.role").value("TEAM"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(content().string(not(containsString("$2a$"))))
                .andReturn();

        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
        assertThat(session).as("successful login must establish a session").isNotNull();
        mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(activeTeamId.toString()))
                .andExpect(jsonPath("$.loginId").value(ACTIVE_LOGIN_ID))
                .andExpect(jsonPath("$.role").value("TEAM"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());

        assertThat(auditLogService.getAuditLogsForEntity("TEAM", activeTeamId))
                .extracting(AuditLog::getAction)
                .contains("TEAM_LOGIN");
    }

    @Test
    void teamSessionLifecycle_loginMeCsrfLogout_meUnauthorizedAndAuditAttributed() throws Exception {
        MvcResult loginResult = mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(teamLoginJson(ACTIVE_LOGIN_ID, TEAM_PASSWORD)))
                .andExpect(status().isOk())
                .andReturn();

        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
        assertThat(session).as("successful login must establish a session").isNotNull();

        mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(activeTeamId.toString()));

        String csrfToken = JsonPath.read(mockMvc.perform(get("/api/v1/auth/csrf").session(session))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(), "$.token");

        MvcResult logoutResult = mockMvc.perform(post("/api/v1/auth/logout")
                        .session(session)
                        .header("X-CSRF-TOKEN", csrfToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Logged out"))
                .andReturn();

        assertThat(session.isInvalid()).isTrue();
        assertThat(logoutResult.getResponse().getHeader(HttpHeaders.SET_COOKIE))
                .contains("MV_SESSION=");
        mockMvc.perform(get("/api/v1/auth/me").session(session))
                .andExpect(status().isUnauthorized());

        UUID logoutActorId = jdbcTemplate.queryForObject(
                """
                        SELECT actor_team_id
                        FROM audit_logs
                        WHERE entity_type = 'TEAM'
                          AND entity_id = ?
                          AND action = 'TEAM_LOGOUT'
                        ORDER BY created_at DESC
                        LIMIT 1
                        """,
                UUID.class,
                activeTeamId);
        assertThat(logoutActorId)
                .as("logout audit must preserve the authenticated team as actor")
                .isEqualTo(activeTeamId);
    }

    @Test
    void teamLogin_wrongPassword_returnsGeneric401AndAuditsFailure() throws Exception {
        MvcResult result = mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(teamLoginJson(ACTIVE_LOGIN_ID, "WrongPassword1!")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Invalid credentials"))
                .andExpect(jsonPath("$.path").value(TEAM_LOGIN))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("$2a$"))))
                .andReturn();

        assertThat(result.getRequest().getSession(false))
                .as("failed login must not establish a session")
                .isNull();

        assertThat(auditLogService.getAuditLogsForEntity("TEAM", activeTeamId))
                .extracting(AuditLog::getAction)
                .contains("TEAM_LOGIN_FAILED");
    }

    @Test
    void teamLogin_unknownLoginId_returnsSameGenericError() throws Exception {
        mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(teamLoginJson("NoSuchLoginId", "Whatever1!")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Invalid credentials"))
                .andExpect(jsonPath("$.path").value(TEAM_LOGIN))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(content().string(not(containsString("NoSuchLoginId"))))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void teamLogin_inactiveTeam_returnsDistinctInactiveAccountError() throws Exception {
        mockMvc.perform(post(TEAM_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(teamLoginJson(INACTIVE_LOGIN_ID, TEAM_PASSWORD)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("ACCOUNT_INACTIVE"))
                .andExpect(jsonPath("$.message").value("Your account has been deactivated. Please contact the administrator."))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("$2a$"))));
    }

    @Test
    void adminLogin_wrongPassword_returnsGeneric401WithoutModifyingAdminRow() throws Exception {
        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(adminLoginJson(adminUsername, "WrongPassword1!")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Invalid credentials"))
                .andExpect(jsonPath("$.path").value(ADMIN_LOGIN))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("$2a$"))));

        // Read-only proof (approved D7): the single Admin row is byte-for-byte untouched.
        List<AdminUser> admins = adminUserRepository.findAll();
        assertThat(admins).hasSize(1);
        assertThat(admins.get(0).getStatus()).isEqualTo(AdminUserStatus.ACTIVE);
        assertThat(admins.get(0).getPasswordHash()).isEqualTo(adminPasswordHashBefore);
    }

    @Test
    void phase3AuthEndpoints_haveExpectedAnonymousBehavior() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        // Logout is not public: without a CSRF token the request is rejected outright.
        mockMvc.perform(post("/api/v1/auth/logout"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    private void upsertFixtureTeam(String loginId, String teamName, String status) {
        jdbcTemplate.update(
                """
                        INSERT INTO teams
                            (id, team_login_id, team_name, registration_reference,
                             password_hash, status, created_at, updated_at)
                        VALUES (?, ?, ?, NULL, ?, ?, now(), now())
                        ON CONFLICT (team_login_id) DO UPDATE
                        SET password_hash = EXCLUDED.password_hash,
                            status        = EXCLUDED.status,
                            updated_at    = now()
                        """,
                UUID.randomUUID(), loginId, teamName, passwordEncoder.encode(TEAM_PASSWORD), status);
    }

    private static String teamLoginJson(String loginId, String password) {
        return "{\"loginId\":\"" + loginId + "\",\"password\":\"" + password + "\"}";
    }

    private static String adminLoginJson(String username, String password) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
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
