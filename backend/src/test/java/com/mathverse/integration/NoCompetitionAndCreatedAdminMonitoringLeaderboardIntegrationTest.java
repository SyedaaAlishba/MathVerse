package com.mathverse.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.admin.AdminBootstrapOutcome;
import com.mathverse.admin.AdminBootstrapService;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real PostgreSQL verification that admin monitoring and leaderboard reject an
 * empty runtime without inventing data, then load after a supported competition
 * is created.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class NoCompetitionAndCreatedAdminMonitoringLeaderboardIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("no_competition_admin");
    private static final String MONITORING_PATH = "/api/v1/admin/monitoring";
    private static final String LEADERBOARD_PATH = "/api/v1/admin/leaderboard";
    private static final String ADMIN_LOGIN_PATH = "/api/v1/auth/admin/login";
    private static final String COMPETITION_NAME = "No Competition Available Cup";
    private static final String TEAM_NAME = "Created Competition Team";
    private static final String USERNAME = "no-competition-admin";
    private static final String PASSWORD = "NoCompetitionAdminPass1!";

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

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private AdminBootstrapService adminBootstrapService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private CompetitionService competitionService;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    void noCompetitionReturnsNotFoundAndCreatedCompetitionLoadsMonitoringAndLeaderboard() throws Exception {
        AdminBootstrapOutcome outcome = adminBootstrapService.bootstrapInitialAdmin(USERNAME, PASSWORD);
        assertThat(outcome).isEqualTo(AdminBootstrapOutcome.CREATED);
        AdminUser activeAdmin = adminUserRepository.findByUsername(USERNAME).orElseThrow();
        MockHttpSession adminSession = loginAdmin();

        mockMvc.perform(get(MONITORING_PATH).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(nullValue()))
                .andExpect(jsonPath("$.competitionName").value(nullValue()))
                .andExpect(jsonPath("$.competitionStatus").value(nullValue()))
                .andExpect(jsonPath("$.globalPaused").value(false))
                .andExpect(jsonPath("$.currentRound").value(nullValue()))
                .andExpect(jsonPath("$.participatingTeamCount").value(0))
                .andExpect(jsonPath("$.submissionCount").value(0))
                .andExpect(jsonPath("$.pendingVerificationCount").value(0))
                .andExpect(jsonPath("$.healthIndicators").isEmpty());
        mockMvc.perform(get(LEADERBOARD_PATH).session(adminSession))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        UUID teamId = insertActiveTeam();
        Competition created = competitionService.createCompetition(
                COMPETITION_NAME,
                List.of(teamId),
                null,
                activeAdmin);

        mockMvc.perform(get(MONITORING_PATH).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(created.getId().toString()))
                .andExpect(jsonPath("$.competitionName").value(COMPETITION_NAME))
                .andExpect(jsonPath("$.competitionStatus").value("NOT_STARTED"))
                .andExpect(jsonPath("$.globalPaused").value(false))
                .andExpect(jsonPath("$.currentRound").value(nullValue()))
                .andExpect(jsonPath("$.participatingTeamCount").value(1))
                .andExpect(jsonPath("$.submissionCount").value(0))
                .andExpect(jsonPath("$.pendingVerificationCount").value(0))
                .andExpect(jsonPath("$.healthIndicators").isArray());

        mockMvc.perform(get(LEADERBOARD_PATH).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].teamId").value(teamId.toString()))
                .andExpect(jsonPath("$[0].teamName").value(TEAM_NAME))
                .andExpect(jsonPath("$[0].cumulativePoints").value(0))
                .andExpect(jsonPath("$[0].rank").value(1))
                .andExpect(jsonPath("$[0].qualificationStatus").value("NOT_APPLICABLE"));
    }

    private MockHttpSession loginAdmin() throws Exception {
        MvcResult result = mockMvc.perform(post(ADMIN_LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", USERNAME, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private UUID insertActiveTeam() {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO teams (id, team_login_id, registration_reference, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, ?, 'ACTIVE', now(), now())
                """,
                id, "created-competition-team", "REG-created-competition-team", TEAM_NAME,
                passwordEncoder.encode("TeamPass1!"));
        return id;
    }
}
