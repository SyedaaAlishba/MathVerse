package com.mathverse.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.admin.AdminBootstrapOutcome;
import com.mathverse.admin.AdminBootstrapService;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real PostgreSQL + Flyway + Spring Security + MockMvc verification of secure
 * one-time initial-Admin bootstrap against an isolated, empty test-owned schema.
 * The actual {@code mathverse} database / {@code public} schema is untouched.
 * Test credentials are synthetic test-only values, never real credentials.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class AdminBootstrapIntegrationTest {

    private static final String ADMIN_LOGIN = "/api/v1/auth/admin/login";
    private static final String TEST_USERNAME = "bootstrap-admin";
    private static final String TEST_PASSWORD = "BootstrapTestPass1!";

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("admin_bootstrap");

    @DynamicPropertySource
    static void registerIsolatedSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
        // Ignore any ambient bootstrap credentials; this test controls its own fixtures.
        registry.add("ADMIN_BOOTSTRAP_USERNAME", () -> "");
        registry.add("ADMIN_BOOTSTRAP_PASSWORD", () -> "");
    }

    @AfterAll
    static void dropTestSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AdminBootstrapService adminBootstrapService;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void createsExactlyOneActiveAdminOnceAndNewAdminCanUseExistingAdminLoginApi() throws Exception {
        assertThat(adminUserRepository.count()).isZero();

        AdminBootstrapOutcome created =
                adminBootstrapService.bootstrapInitialAdmin(TEST_USERNAME, TEST_PASSWORD);

        assertThat(created).isEqualTo(AdminBootstrapOutcome.CREATED);

        List<AdminUser> allAdmins = adminUserRepository.findAll();
        assertThat(allAdmins).hasSize(1);
        AdminUser admin = allAdmins.get(0);
        assertThat(admin.getUsername()).isEqualTo(TEST_USERNAME);
        assertThat(admin.getStatus()).isEqualTo(AdminUserStatus.ACTIVE);
        assertThat(admin.getPasswordHash())
                .isNotEqualTo(TEST_PASSWORD)
                .doesNotContain(TEST_PASSWORD);
        assertThat(admin.getPasswordHash()).startsWith("$2");
        assertThat(passwordEncoder.matches(TEST_PASSWORD, admin.getPasswordHash())).isTrue();
        assertThat(passwordEncoder.matches("NotThePassword1!", admin.getPasswordHash())).isFalse();
        assertThat(adminUserRepository.findByStatus(AdminUserStatus.ACTIVE)).hasSize(1);

        // A second bootstrap attempt — even with different credentials — creates nothing.
        AdminBootstrapOutcome repeated =
                adminBootstrapService.bootstrapInitialAdmin("another-admin", "AnotherPass1!");
        assertThat(repeated).isEqualTo(AdminBootstrapOutcome.SKIPPED_ACTIVE_ADMIN_EXISTS);
        assertThat(adminUserRepository.count()).isEqualTo(1);

        String loginBody = objectMapper.writeValueAsString(Map.of(
                "username", TEST_USERNAME,
                "password", TEST_PASSWORD
        ));

        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.userId").value(admin.getId().toString()))
                .andExpect(jsonPath("$.username").value(TEST_USERNAME))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(content().string(not(containsString(TEST_PASSWORD))))
                .andExpect(content().string(not(containsString(admin.getPasswordHash()))));

        // Wrong password on the same ACTIVE Admin stays rejected with the generic error.
        String wrongPasswordBody = objectMapper.writeValueAsString(Map.of(
                "username", TEST_USERNAME,
                "password", "DefinitelyWrong1!"
        ));
        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongPasswordBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.message").value("Invalid credentials"))
                .andExpect(content().string(not(containsString("DefinitelyWrong1!"))));

        // Re-run login with correct credentials after the failed attempt still succeeds.
        mockMvc.perform(post(ADMIN_LOGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"));

        // Final state: still exactly one ACTIVE Admin, nothing else created.
        assertThat(adminUserRepository.count()).isEqualTo(1);
        assertThat(adminUserRepository.findByStatus(AdminUserStatus.ACTIVE)).hasSize(1);
    }
}
