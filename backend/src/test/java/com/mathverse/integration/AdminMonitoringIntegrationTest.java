package com.mathverse.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.admin.AdminBootstrapOutcome;
import com.mathverse.admin.AdminBootstrapService;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionService;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import com.mathverse.round.Round;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real PostgreSQL + Flyway + Spring Security + MockMvc verification for
 * {@code GET /api/v1/admin/monitoring} on an isolated test-owned schema.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class AdminMonitoringIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("admin_monitoring");
    private static final String MONITORING_PATH = "/api/v1/admin/monitoring";
    private static final String ADMIN_LOGIN_PATH = "/api/v1/auth/admin/login";
    private static final String TEAM_LOGIN_PATH = "/api/v1/auth/team/login";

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
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private AdminBootstrapService adminBootstrapService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private CompetitionService competitionService;
    @Autowired private CompetitionRepository competitionRepository;
    @Autowired private RoundRepository roundRepository;
    @Autowired private QuestionService questionService;

    @Test
    void v23MigrationGrantsRuntimePrivilegesOnCompetitionTeamsAndRoundQuestions() {
        Boolean roleExists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'mathverse_app')",
                Boolean.class);
        assertThat(roleExists).isTrue();

        Boolean canSelectCompetitionTeams = jdbcTemplate.queryForObject(
                "SELECT has_table_privilege('mathverse_app', ?, 'SELECT')",
                Boolean.class,
                TEST_SCHEMA + ".competition_teams");
        Boolean canSelectRoundQuestions = jdbcTemplate.queryForObject(
                "SELECT has_table_privilege('mathverse_app', ?, 'SELECT')",
                Boolean.class,
                TEST_SCHEMA + ".round_questions");

        assertThat(canSelectCompetitionTeams).isTrue();
        assertThat(canSelectRoundQuestions).isTrue();
    }

    @Test
    void monitoringEnforcesAuthAndReturnsSnapshotForActiveAdminAgainstPostgreSql() throws Exception {
        // 1. Unauthenticated -> 401
        mockMvc.perform(get(MONITORING_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTHENTICATION_REQUIRED"));

        // 2. Provision ACTIVE Admin and login via real HTTP session
        String adminUsername = "mon-admin";
        String adminPassword = "MonitoringAdminPass1!";
        AdminBootstrapOutcome outcome = adminBootstrapService.bootstrapInitialAdmin(adminUsername, adminPassword);
        assertThat(outcome).isEqualTo(AdminBootstrapOutcome.CREATED);
        AdminUser activeAdmin = adminUserRepository.findByUsername(adminUsername).orElseThrow();

        MockHttpSession adminSession = loginAdmin(adminUsername, adminPassword);

        // 3. Provision ACTIVE Team and login via real HTTP session -> 403 on admin monitoring
        UUID teamId = insertActiveTeam("mon-team-1", "Monitoring Team 1", "TeamPass1!");
        UUID teamTwoId = insertActiveTeam("mon-team-2", "Monitoring Team 2", "TeamPass1!");
        MockHttpSession teamSession = loginTeam("mon-team-1", "TeamPass1!");

        mockMvc.perform(get(MONITORING_PATH).session(teamSession))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 4. INACTIVE Admin -> 403
        AdminUser inactiveAdmin = insertInactiveAdmin("inactive-mon-admin");
        AuthPrincipal inactivePrincipal = new AuthPrincipal(
                inactiveAdmin.getId(), inactiveAdmin.getUsername(), inactiveAdmin.getDisplayName(), AuthPrincipal.Role.ADMIN);
        mockMvc.perform(get(MONITORING_PATH).with(authentication(new UsernamePasswordAuthenticationToken(
                        inactivePrincipal, null, List.of(new SimpleGrantedAuthority(inactivePrincipal.authority()))))))
                .andExpect(status().isForbidden())
                // Inactive ADMIN reaches the controller, which throws ForbiddenOperationException
                // (API error contract: FORBIDDEN_OPERATION), not the generic framework FORBIDDEN code.
                .andExpect(jsonPath("$.code").value("FORBIDDEN_OPERATION"));

        // 5. No competition yet -> 200 with empty snapshot (not 404)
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

        // 6. Create NOT_STARTED competition with enrolled teams, no active round -> 200
        Competition competition = competitionService.createCompetition("Monitoring Cup", activeAdmin);
        jdbcTemplate.update(
                "INSERT INTO competition_teams (id, competition_id, team_id, created_at) VALUES (?::uuid, ?::uuid, ?::uuid, now())",
                UUID.randomUUID(), competition.getId(), teamId);
        jdbcTemplate.update(
                "INSERT INTO competition_teams (id, competition_id, team_id, created_at) VALUES (?::uuid, ?::uuid, ?::uuid, now())",
                UUID.randomUUID(), competition.getId(), teamTwoId);

        mockMvc.perform(get(MONITORING_PATH).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(competition.getId().toString()))
                .andExpect(jsonPath("$.competitionName").value("Monitoring Cup"))
                .andExpect(jsonPath("$.competitionStatus").value("NOT_STARTED"))
                .andExpect(jsonPath("$.globalPaused").value(false))
                .andExpect(jsonPath("$.currentRound").value(nullValue()))
                .andExpect(jsonPath("$.participatingTeamCount").value(2))
                .andExpect(jsonPath("$.submissionCount").value(0))
                .andExpect(jsonPath("$.pendingVerificationCount").value(0))
                .andExpect(jsonPath("$.healthIndicators[0].code").value("ROUND_CLOSURE"))
                .andExpect(jsonPath("$.healthIndicators[0].status").value("HEALTHY"));

        // 7. Activate Round 1 with a future deadline and Round 2 RESULTS_PENDING + 1 submission -> 200
        List<Round> rounds = roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId());
        Round round1 = rounds.get(0);
        Round round2 = rounds.get(1);
        Instant now = Instant.now();
        jdbcTemplate.update(
                "UPDATE rounds SET status = 'ACTIVE', started_at = ?, deadline_at = ? WHERE id = ?::uuid",
                java.sql.Timestamp.from(now.minusSeconds(60)),
                java.sql.Timestamp.from(now.plusSeconds(600)),
                round1.getId());
        jdbcTemplate.update(
                "UPDATE rounds SET status = 'RESULTS_PENDING', started_at = ?, deadline_at = ?, closed_at = ? WHERE id = ?::uuid",
                java.sql.Timestamp.from(now.minusSeconds(120)),
                java.sql.Timestamp.from(now.minusSeconds(30)),
                java.sql.Timestamp.from(now.minusSeconds(30)),
                round2.getId());

        Question q = questionService.createQuestion(new QuestionInput(
                round1.getId(),
                QuestionScope.MAIN,
                "What is 2 + 2?",
                ContentFormat.PLAIN_TEXT,
                null,
                null,
                QuestionDifficulty.EASY,
                100,
                List.of(
                        new QuestionInput.QuestionOptionInput(OptionLabel.A, "3", ContentFormat.PLAIN_TEXT, null, null, false),
                        new QuestionInput.QuestionOptionInput(OptionLabel.B, "4", ContentFormat.PLAIN_TEXT, null, null, true),
                        new QuestionInput.QuestionOptionInput(OptionLabel.C, "5", ContentFormat.PLAIN_TEXT, null, null, false),
                        new QuestionInput.QuestionOptionInput(OptionLabel.D, "6", ContentFormat.PLAIN_TEXT, null, null, false)
                )
        ), activeAdmin);
        UUID correctOptionId = jdbcTemplate.queryForObject(
                "SELECT id FROM question_options WHERE question_id = ?::uuid AND is_correct = true",
                UUID.class,
                q.getId());
        jdbcTemplate.update(
                """
                INSERT INTO submissions (id, team_id, question_id, selected_option_id, round_id, tie_break_question_id, submitted_at, is_correct, points_awarded, created_at, competition_id)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?::uuid, ?::uuid, NULL, now(), true, 100, now(), ?::uuid)
                """,
                UUID.randomUUID(), teamId, q.getId(), correctOptionId, round1.getId(), competition.getId());

        mockMvc.perform(get(MONITORING_PATH).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentRound.roundId").value(round1.getId().toString()))
                .andExpect(jsonPath("$.currentRound.roundNumber").value(1))
                .andExpect(jsonPath("$.currentRound.status").value("ACTIVE"))
                .andExpect(jsonPath("$.participatingTeamCount").value(2))
                .andExpect(jsonPath("$.submissionCount").value(1))
                .andExpect(jsonPath("$.pendingVerificationCount").value(1))
                .andExpect(jsonPath("$.healthIndicators[0].status").value("HEALTHY"));

        // 8. Pause Round 1 -> remainingSeconds uses remainingSecondsAtPause
        jdbcTemplate.update(
                "UPDATE rounds SET status = 'PAUSED', paused_at = now(), remaining_seconds_at_pause = 420 WHERE id = ?::uuid",
                round1.getId());

        mockMvc.perform(get(MONITORING_PATH).session(adminSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentRound.status").value("PAUSED"))
                .andExpect(jsonPath("$.currentRound.remainingSeconds").value(420));
    }

    private MockHttpSession loginAdmin(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post(ADMIN_LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private MockHttpSession loginTeam(String loginId, String password) throws Exception {
        MvcResult result = mockMvc.perform(post(TEAM_LOGIN_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("loginId", loginId, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private UUID insertActiveTeam(String loginId, String name, String rawPassword) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO teams (id, team_login_id, registration_reference, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, ?, 'ACTIVE', now(), now())
                """,
                id, loginId, "REG-" + loginId, name, passwordEncoder.encode(rawPassword));
        return id;
    }

    private AdminUser insertInactiveAdmin(String username) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, 'INACTIVE', now(), now())
                """,
                id, username, passwordEncoder.encode("InactivePass1!"), "Inactive Admin");
        return adminUserRepository.findById(id).orElseThrow();
    }
}
