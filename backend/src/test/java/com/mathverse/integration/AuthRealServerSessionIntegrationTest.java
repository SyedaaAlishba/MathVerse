package com.mathverse.integration;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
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
 * Real servlet-container verification that Admin login creates a persistent
 * {@code MV_SESSION} session which can restore {@code /me} on a fresh client.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class AuthRealServerSessionIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("auth_real_server");
    private static final String USERNAME = "real-server-admin";
    private static final String PASSWORD = "RealServerAdminPass1!";

    @DynamicPropertySource
    static void registerIsolatedSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
        registry.add("ADMIN_BOOTSTRAP_USERNAME", () -> "");
        registry.add("ADMIN_BOOTSTRAP_PASSWORD", () -> "");
    }

    @AfterAll
    static void dropIsolatedSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PasswordEncoder passwordEncoder;

    @LocalServerPort private int port;

    @Test
    void successfulAdminLoginPersistsMvSessionAndRestoresMeAfterRefresh() throws Exception {
        UUID adminId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, 'ACTIVE', now(), now())
                """,
                adminId, USERNAME, passwordEncoder.encode(PASSWORD), "Real Server Admin");

        CookieManager cookies = new CookieManager();
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        String base = "http://localhost:" + port + "/api/v1";

        HttpResponse<String> anonymousMe = client.send(
                HttpRequest.newBuilder(URI.create(base + "/auth/me")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(anonymousMe.statusCode()).isEqualTo(401);

        HttpResponse<String> login = client.send(HttpRequest.newBuilder(URI.create(base + "/auth/admin/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"username\":\"" + USERNAME + "\",\"password\":\"" + PASSWORD + "\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());

        assertThat(login.statusCode()).isEqualTo(200);
        assertThat(login.body()).contains("\"userId\":\"" + adminId + "\"");
        assertThat(login.body()).contains("\"username\":\"" + USERNAME + "\"");
        assertThat(login.body()).contains("\"role\":\"ADMIN\"");
        assertThat(login.body()).doesNotContain("password", "passwordHash", "sessionId", PASSWORD);

        List<String> setCookies = login.headers().allValues("set-cookie");
        String sessionCookieHeader = setCookies.stream()
                .filter(value -> value.startsWith("MV_SESSION="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Login did not emit an MV_SESSION Set-Cookie header"));
        assertThat(sessionCookieHeader).contains("MV_SESSION=");
        assertThat(sessionCookieHeader).doesNotContain("MV_SESSION=;");
        assertThat(sessionCookieHeader).contains("Path=/");
        assertThat(sessionCookieHeader).contains("HttpOnly");
        assertThat(sessionCookieHeader).contains("SameSite=Lax");
        assertThat(cookies.getCookieStore().getCookies())
                .anyMatch(cookie -> "MV_SESSION".equals(cookie.getName()) && !cookie.getValue().isBlank());

        HttpResponse<String> me = client.send(
                HttpRequest.newBuilder(URI.create(base + "/auth/me")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(me.body()).contains("\"userId\":\"" + adminId + "\"");
        assertThat(me.body()).contains("\"role\":\"ADMIN\"");

        // A fresh client represents a page refresh: no in-memory auth state, only
        // the persisted MV_SESSION cookie in the shared cookie store.
        HttpClient refreshedClient = HttpClient.newBuilder().cookieHandler(cookies).build();
        HttpResponse<String> restoredMe = refreshedClient.send(
                HttpRequest.newBuilder(URI.create(base + "/auth/me")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(restoredMe.statusCode()).isEqualTo(200);
        assertThat(restoredMe.body()).contains("\"userId\":\"" + adminId + "\"");
        assertThat(restoredMe.body()).contains("\"username\":\"" + USERNAME + "\"");
        assertThat(restoredMe.body()).contains("\"role\":\"ADMIN\"");
    }
}
