package com.mathverse.integration;

import com.jayway.jsonpath.JsonPath;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.auth.AuthSessionService;
import com.mathverse.security.AuthorizationHardeningRoutes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real session integration: a session established while ACTIVE stops working on
 * every Admin or Team endpoint once the underlying account is no longer ACTIVE.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class InactiveAccountSessionIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String CSRF = "/api/v1/auth/csrf";
    private static final String ME = "/api/v1/auth/me";
    private static final String XSRF_HEADER = "X-CSRF-TOKEN";

    @Autowired private MockMvc mockMvc;
    @Autowired private AuthSessionService authSessionService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private UUID adminId;
    private AdminUserStatus originalAdminStatus;
    private UUID teamId;

    @AfterEach
    void restoreFixtures() {
        if (adminId != null && originalAdminStatus != null) {
            jdbcTemplate.update("UPDATE admin_users SET status = ?, updated_at = now() WHERE id = ?",
                    originalAdminStatus.name(), adminId);
        }
        SecurityContextHolder.clearContext();
    }

    @Test
    void inactiveAdmin_withExistingSession_cannotUseAnyAdminEndpoint() throws Exception {
        AdminUser admin = firstAdmin();
        adminId = admin.getId();
        originalAdminStatus = admin.getStatus() == null ? AdminUserStatus.ACTIVE : admin.getStatus();
        forceAdminStatus(adminId, AdminUserStatus.ACTIVE);

        MockHttpSession session = session(new AuthPrincipal(
                admin.getId(),
                admin.getUsername(),
                admin.getDisplayName(),
                AuthPrincipal.Role.ADMIN));
        String csrfToken = csrfToken(session);

        mockMvc.perform(get(ME).session(session)).andExpect(status().isOk());
        forceAdminStatus(adminId, AdminUserStatus.INACTIVE);

        assertAllRoutesRejected(AuthorizationHardeningRoutes.adminRoutes(), session, csrfToken);
        // Rejections are per request; the existing session was never upgraded or replaced.
        assertThat(session.isInvalid()).isFalse();
    }

    @Test
    void inactiveTeam_withExistingSession_cannotUseAnyTeamEndpoint() throws Exception {
        teamId = UUID.randomUUID();
        String loginId = "phase6-inactive-team-" + UUID.randomUUID();
        insertTeam(teamId, loginId);

        MockHttpSession session = session(new AuthPrincipal(
                teamId, loginId, "Phase Six Inactive Team", AuthPrincipal.Role.TEAM));
        String csrfToken = csrfToken(session);

        mockMvc.perform(get(ME).session(session)).andExpect(status().isOk());
        jdbcTemplate.update("UPDATE teams SET status = 'INACTIVE', updated_at = now() WHERE id = ?", teamId);

        // First protected request is rejected with the distinguishable inactive-account response.
        AuthorizationHardeningRoutes.Route first = AuthorizationHardeningRoutes.teamRoutes().get(0);
        MockHttpServletRequestBuilder request = AuthorizationHardeningRoutes.request(first).session(session);
        if (first.unsafe()) {
            request.header(XSRF_HEADER, csrfToken);
        }
        MvcResult result = mockMvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        String body = result.getResponse().getContentAsString();
        assertThat(body).contains("\"code\":\"ACCOUNT_INACTIVE\"");
        assertThat(body).contains("Your account has been deactivated. Please contact the administrator.");
        assertThat(body).doesNotContain("passwordHash", "answerKey", "isCorrect");
        assertThat(session.isInvalid()).isTrue();

        // After session invalidation, subsequent protected requests are also rejected.
        MvcResult afterInvalidation = mockMvc.perform(get(ME).session(session)).andReturn();
        int postInvalidationStatus = afterInvalidation.getResponse().getStatus();
        assertThat(postInvalidationStatus).as("stale session must be rejected after invalidation")
                .isIn(401, 403);
        if (postInvalidationStatus == 403) {
            assertThat(afterInvalidation.getResponse().getContentAsString()).contains("\"code\":\"ACCOUNT_INACTIVE\"");
        }
    }

    @Test
    void inactiveAdmin_withExistingSession_cannotReadSessionIdentity() throws Exception {
        AdminUser admin = firstAdmin();
        adminId = admin.getId();
        originalAdminStatus = admin.getStatus() == null ? AdminUserStatus.ACTIVE : admin.getStatus();
        forceAdminStatus(adminId, AdminUserStatus.ACTIVE);
        MockHttpSession session = session(new AuthPrincipal(
                admin.getId(), admin.getUsername(), admin.getDisplayName(), AuthPrincipal.Role.ADMIN));
        mockMvc.perform(get(ME).session(session)).andExpect(status().isOk());

        forceAdminStatus(adminId, AdminUserStatus.LOCKED);
        mockMvc.perform(get(ME).session(session)).andExpect(status().isForbidden());
    }

    @Test
    void inactiveTeam_withExistingSession_cannotReadSessionIdentity() throws Exception {
        teamId = UUID.randomUUID();
        String loginId = "phase6-locked-team-" + UUID.randomUUID();
        insertTeam(teamId, loginId);
        MockHttpSession session = session(new AuthPrincipal(
                teamId, loginId, "Phase Six Locked Team", AuthPrincipal.Role.TEAM));
        mockMvc.perform(get(ME).session(session)).andExpect(status().isOk());

        jdbcTemplate.update("UPDATE teams SET status = 'INACTIVE', updated_at = now() WHERE id = ?", teamId);
        mockMvc.perform(get(ME).session(session))
                .andExpect(status().isForbidden())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("ACCOUNT_INACTIVE"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message").value("Your account has been deactivated. Please contact the administrator."));
    }

    private void assertAllRoutesRejected(List<AuthorizationHardeningRoutes.Route> routes,
                                         MockHttpSession session, String csrfToken) throws Exception {
        for (AuthorizationHardeningRoutes.Route route : routes) {
            MockHttpServletRequestBuilder request = AuthorizationHardeningRoutes.request(route).session(session);
            if (route.unsafe()) {
                request.header(XSRF_HEADER, csrfToken);
            }
            MvcResult result = mockMvc.perform(request).andReturn();
            int actualStatus = result.getResponse().getStatus();
            String body = result.getResponse().getContentAsString();
            assertThat(actualStatus).as("%s %s (%s): %s", route.method(), route.path(), route.name(), body).isEqualTo(403);
            assertThat(body).as("safe error body for %s", route.name()).doesNotContain("passwordHash", "answerKey", "isCorrect");
        }
    }

    private String csrfToken(MockHttpSession session) throws Exception {
        MvcResult result = mockMvc.perform(get(CSRF).session(session)).andExpect(status().isOk()).andReturn();
        String body = result.getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.token");
        assertThat(token).isNotBlank();
        return token;
    }

    private MockHttpSession session(AuthPrincipal principal) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        MockHttpServletResponse response = new MockHttpServletResponse();
        authSessionService.establishSession(request, response, principal);
        jakarta.servlet.http.HttpSession session = request.getSession(false);
        assertThat(session).isNotNull();
        MockHttpSession mockSession = (MockHttpSession) session;
        // The session keeps its pre-existing authenticated principal; account state is
        // re-checked against PostgreSQL on each protected request.
        return mockSession;
    }

    private AdminUser firstAdmin() {
        ensureSeededAdmin();
        List<AdminUser> admins = adminUserRepository.findAll();
        assertThat(admins).as("an existing Admin fixture is required").isNotEmpty();
        AdminUser admin = admins.get(0);
        // Shape check only; credentials are never read, printed, or modified here.
        Optional<AdminUser> loaded = adminUserRepository.findById(admin.getId());
        assertThat(loaded).isPresent();
        return loaded.get();
    }

    private void forceAdminStatus(UUID id, AdminUserStatus status) {
        jdbcTemplate.update("UPDATE admin_users SET status = ?, updated_at = now() WHERE id = ?", status.name(), id);
    }

    private void insertTeam(UUID id, String loginId) {
        jdbcTemplate.update(
                """
                        INSERT INTO teams
                            (id, team_login_id, team_name, registration_reference,
                             password_hash, status, created_at, updated_at)
                        VALUES (?, ?, ?, NULL, ?, 'ACTIVE', now(), now())
                        """,
                id, loginId, "Phase Six Inactive Team", "not-a-real-secret");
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
