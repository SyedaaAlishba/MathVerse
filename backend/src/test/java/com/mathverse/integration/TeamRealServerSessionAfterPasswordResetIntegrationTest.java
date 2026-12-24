package com.mathverse.integration;

import com.jayway.jsonpath.JsonPath;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.auth.AuthSessionService;
import com.mathverse.team.TeamService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real servlet-container verification for the F-12 Team authentication flow:
 * a Team logs in with no pre-existing session, receives an {@code MV_SESSION}
 * cookie that carries an authenticated security context, can reach protected
 * Team endpoints, survives an Admin password reset + re-login with the new
 * temporary password, and continues to reach protected Team endpoints
 * afterward.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class TeamRealServerSessionAfterPasswordResetIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("team_real_server_pw_reset");
    private static final String TEAM_LOGIN_ID = "team-real-server-1";
    private static final String TEAM_PASSWORD = "OriginalTeamPass1!";
    private static final String NEW_PASSWORD = "ResetTeamPass2!";

    @DynamicPropertySource
    static void registerIsolatedSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
        registry.add("ADMIN_BOOTSTRAP_USERNAME", () -> "");
        registry.add("ADMIN_BOOTSTRAP_PASSWORD", () -> "");
    }

    @AfterEach
    void dropIsolatedSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private TeamService teamService;
    @Autowired private AuthSessionService authSessionService;

    @LocalServerPort private int port;

    @Test
    void teamLoginAfterPasswordReset_keepsNewSessionValidForProtectedTeamEndpoints() throws Exception {
        UUID teamId = UUID.randomUUID();
        seedAdminTeamAndCompetition(teamId);

        String base = "http://localhost:" + port + "/api/v1";
        String teamLogin = base + "/auth/team/login";
        String csrf = base + "/auth/csrf";
        String me = base + "/auth/me";
        String state = base + "/team/state";
        String competition = base + "/team/competition";
        String superOver = base + "/team/super-over";

        // ------------------------------------------------------------------
        // 1. Team logs in with no pre-existing session (fresh browser).
        // ------------------------------------------------------------------
        CookieManager cookies = new CookieManager();
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> login = client.send(
                HttpRequest.newBuilder(URI.create(teamLogin))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"loginId\":\"" + TEAM_LOGIN_ID + "\",\"password\":\"" + TEAM_PASSWORD + "\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.body()).contains("\"teamId\":\"" + teamId + "\"");

        String sessionId = extractSessionId(login);
        assertThat(sessionId).isNotBlank();

        // ------------------------------------------------------------------
        // 2. CSRF bootstrap returns 200 with the session cookie attached.
        // ------------------------------------------------------------------
        HttpResponse<String> csrfResp = client.send(
                HttpRequest.newBuilder(URI.create(csrf)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(csrfResp.statusCode()).isEqualTo(200);
        String csrfToken = JsonPath.read(csrfResp.body(), "$.token");
        assertThat(csrfToken).isNotBlank();

        // ------------------------------------------------------------------
        // 3. Protected Team endpoints return 200 with the session cookie.
        // ------------------------------------------------------------------
        assertThat(getStatus(client, state)).isEqualTo(200);
        assertThat(getStatus(client, competition)).isEqualTo(200);
        assertThat(getStatus(client, me)).isEqualTo(200);

        // ------------------------------------------------------------------
        // 4. Admin resets the team password (via service, bypassing HTTP admin auth).
        // ------------------------------------------------------------------
        AdminUser admin = adminUserRepository.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("no admin"));
        teamService.resetTeamPassword(teamId, NEW_PASSWORD, "F-12 regression test", admin);

        // ------------------------------------------------------------------
        // 5. Old team session cookie no longer works on protected endpoints.
        // ------------------------------------------------------------------
        int oldCookieStatus = getStatusWithCookie(client, state, sessionId);
        assertThat(oldCookieStatus).isIn(401, 403);

        // ------------------------------------------------------------------
        // 6. Team logs in again with the NEW temporary password (fresh client).
        // ------------------------------------------------------------------
        CookieManager freshCookies = new CookieManager();
        HttpClient freshClient = HttpClient.newBuilder().cookieHandler(freshCookies).build();

        HttpResponse<String> reLogin = freshClient.send(
                HttpRequest.newBuilder(URI.create(teamLogin))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"loginId\":\"" + TEAM_LOGIN_ID + "\",\"password\":\"" + NEW_PASSWORD + "\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(reLogin.statusCode()).isEqualTo(200);
        assertThat(reLogin.body()).contains("\"teamId\":\"" + teamId + "\"");

        String newSessionId = extractSessionId(reLogin);
        assertThat(newSessionId).isNotBlank();
        assertThat(newSessionId).isNotEqualTo(sessionId);

        // ------------------------------------------------------------------
        // 7. CSRF with the new session returns 200.
        // ------------------------------------------------------------------
        assertThat(getStatus(freshClient, csrf)).isEqualTo(200);

        // ------------------------------------------------------------------
        // 8. Protected Team endpoints return 200 with the NEW session cookie.
        //    This is the core F-12 requirement: newly authenticated sessions
        //    must remain valid after password reset invalidation.
        // ------------------------------------------------------------------
        assertThat(getStatus(freshClient, state)).isEqualTo(200);
        assertThat(getStatus(freshClient, competition)).isEqualTo(200);
        assertThat(getStatus(freshClient, me)).isEqualTo(200);

        // Super Over team endpoint: 200 if configured, 404 if not — neither is an auth failure.
        assertThat(getStatus(freshClient, superOver)).isIn(200, 404);
    }

    private static int getStatus(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private static int getStatusWithCookie(HttpClient client, String url, String sessionId) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(url))
                        .header("Cookie", "MV_SESSION=" + sessionId)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private static String extractSessionId(HttpResponse<String> response) {
        return response.headers().allValues("set-cookie").stream()
                .filter(value -> value.startsWith("MV_SESSION="))
                .findFirst()
                .map(value -> value.split(";")[0].split("=", 2)[1])
                .orElse(null);
    }

    private void seedAdminTeamAndCompetition(UUID teamId) {
        UUID competitionId = UUID.randomUUID();
        List<AdminUser> admins = adminUserRepository.findAll();
        if (admins.isEmpty()) {
            jdbcTemplate.update("""
                    INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                    VALUES (?::uuid, ?, ?, ?, 'ACTIVE', now(), now())
                    """, UUID.randomUUID(), "reset-test-admin",
                    "$2a$10$integrationtestdummyhash", "Reset Test Admin");
        }

        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, global_paused, created_at, updated_at)
                VALUES (?, ?, 'ACTIVE', false, now(), now())
                """,
                competitionId, "F-12 Test Competition");

        jdbcTemplate.update("""
                INSERT INTO teams
                    (id, team_login_id, team_name, registration_reference,
                     password_hash, status, created_at, updated_at)
                VALUES (?, ?, ?, NULL, ?, 'ACTIVE', now(), now())
                """,
                teamId, TEAM_LOGIN_ID, "F-12 Real Server Team",
                passwordEncoder.encode(TEAM_PASSWORD));
    }
}
