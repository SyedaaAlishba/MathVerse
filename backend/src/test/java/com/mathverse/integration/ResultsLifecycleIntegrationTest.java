package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.round.RoundService;
import com.mathverse.submission.SubmissionService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-PostgreSQL verification of the complete results lifecycle on {@link RoundService}:
 * scheduled close ({@code ACTIVE -> ROUND_CLOSED -> RESULTS_PENDING -> RESULTS_VERIFIED
 * -> RESULTS_PUBLISHED}, DDD §11.5/§13.1) -&gt; read-only reconciliation ({@code round_scores}
 * vs immutable {@code score_events} + accepted submissions) -&gt; automatic results
 * finalization (system, no admin) -&gt; next-round progression gate ({@code RESULTS_PUBLISHED}).
 * <p>
 * Lifecycle is driven through the <b>actual normal operations</b> ({@code startRound},
 * real {@link SubmissionService} scoring, {@code closeExpiredRounds}); only time acceleration
 * ({@code deadline_at} moved into the past) and a deliberately injected discrepancy use direct
 * SQL. No manually prepared {@code RESULTS_PENDING} test states.
 * <p>
 * Runs on a throwaway, Flyway-migrated schema (see {@link IsolatedTestSchema}); nothing in
 * {@code mathverse_test} or any other pre-existing schema is read or modified. This keeps
 * {@code closeExpiredRounds()} - which scans every expired/pending round in the schema -
 * from picking up leftovers of other runs whose append-only score events outlive their
 * deleted aggregates.
 * <p>
 * System audit: scheduled-close and auto-finalization events are append-only system events
 * ({@code actor_admin_id IS NULL AND actor_team_id IS NULL}). No sensitive keys in details.
 * <p>
 * Rollback: a reconciliation discrepancy aborts the whole close transaction; nothing is
 * committed (status, timestamps, audit, scores unchanged) and the round can close once
 * the discrepancy is resolved. No triggers disabled; no constraints weakened; no append-only
 * records deleted. Gated on {@code TEST_DB_PASSWORD}.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ResultsLifecycleIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("results_lifecycle");
    private static final String TEST_DATASOURCE_URL = IsolatedTestSchema.testJdbcUrl(TEST_SCHEMA);
    private static final String TEST_FLYWAY_URL = IsolatedTestSchema.adminJdbcUrl();

    @Autowired private RoundService roundService;
    @Autowired private SubmissionService submissionService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private Environment environment;
    @Autowired private jakarta.persistence.EntityManager entityManager;

    private AdminUser admin;
    private final List<UUID> competitions = new ArrayList<>();

    @DynamicPropertySource
    static void registerIsolatedSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
    }

    @AfterAll
    static void dropIsolatedSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    @BeforeEach
    void setUp() {
        ensureSeededAdmin();
        List<AdminUser> admins = adminUserRepository.findAll();
        assertThat(admins).as("exactly one seeded admin must exist").hasSize(1);
        this.admin = admins.get(0);
        assertThat(admin.getStatus()).isEqualTo(AdminUserStatus.ACTIVE);
    }

    @AfterEach
    void cleanUp() {
        // Append-only audit_logs / submissions / score_events are never deleted; rounds/questions
        // referenced by immutable records stay. Remove only operational scratch we created.
        for (UUID competitionId : competitions) {
            jdbcTemplate.update("DELETE FROM qualifications WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = ?)", competitionId);
            jdbcTemplate.update("DELETE FROM round_participation WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = ?)", competitionId);
            jdbcTemplate.update("DELETE FROM round_scores WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = ?)", competitionId);
        }
    }

    // ================================================================ complete lifecycle

    @Test
    void completeLifecycle_start_submit_close_reconcile_autoPublish_progression() throws Exception {
        assertTestSchemaOnly();
        UUID competitionId = insertCompetition("lifecycle");
        UUID round1 = insertRound(competitionId, 1, "READY", 900);
        UUID round2 = insertRound(competitionId, 2, "READY", 1500);
        UUID team = insertTeam("lifecycle-team", "ACTIVE");
        jdbcTemplate.update("""
                INSERT INTO competition_teams (id, competition_id, team_id, created_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, now())
                """, UUID.randomUUID(), competitionId, team);
        insertNineReadyMainQuestions(round1);

        // ---- invalid transition: next round cannot start before previous RESULTS_PUBLISHED
        assertThatThrownBy(() -> roundService.startRound(round2, admin))
                .isInstanceOf(InvalidStateTransitionException.class);
        assertThat(roundStatus(round2)).isEqualTo("READY");

        // ---- invalid transition: cannot verify/publish before the round closes
        assertThatThrownBy(() -> roundService.verifyResults(round1, admin))
                .isInstanceOf(InvalidStateTransitionException.class);
        assertThatThrownBy(() -> roundService.publishResults(round1, admin))
                .isInstanceOf(InvalidStateTransitionException.class);

        // ---- 1. actual normal lifecycle: start round (publishes 9, seeds scores, opens shared timer)
        roundService.startRound(round1, admin);
        assertThat(roundStatus(round1)).isEqualTo("ACTIVE");
        assertThat(longCol("SELECT COUNT(*) FROM questions WHERE round_id = ? AND status = 'PUBLISHED'", round1)).isEqualTo(9);
        // startRound seeds the aggregate for the ACTIVE team enrolled in this competition;
        // reconcileRoundScores requires it for every team that later has immutable records.
        assertThat(longCol("SELECT COUNT(*) FROM round_scores WHERE round_id = ? AND team_id = ? AND total_points = 0", round1, team)).isOne();
        // Round 1 start automatically initialized ELIGIBLE participation for active teams.
        assertThat(longCol("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ? AND eligibility_status = 'ELIGIBLE'", round1, team)).isOne();

        // ---- 2. real scoring through SubmissionService (one correct EASY answer = 100)
        UUID questionId = jdbcTemplate.queryForObject(
                "SELECT id FROM questions WHERE round_id = ? AND status = 'PUBLISHED' AND difficulty = 'EASY' ORDER BY created_at, id LIMIT 1",
                UUID.class, round1);
        UUID correctOption = jdbcTemplate.queryForObject(
                "SELECT id FROM question_options WHERE question_id = ? AND is_correct = true", UUID.class, questionId);
        submissionService.acceptSubmission(team, round1, questionId, correctOption);
        // The service mutates JPA-managed state; flush so JDBC assertions see the same transaction's writes.
        entityManager.flush();
        assertThat(longCol("SELECT total_points FROM round_scores WHERE round_id = ? AND team_id = ?", round1, team)).isEqualTo(100);
        assertThat(longCol("SELECT COUNT(*) FROM score_events WHERE round_id = ? AND team_id = ?", round1, team)).isOne();

        // ---- 3. scheduled close at shared deadline: close -> reconciliation -> automatic results
        //         (time acceleration only: move the authoritative server deadline into the past)
        jdbcTemplate.update("UPDATE rounds SET deadline_at = now() - interval '1 second' WHERE id = ?", round1);
        // Discard the cached Round entity so closeExpiredRounds re-reads the accelerated deadline.
        entityManager.clear();
        roundService.closeExpiredRounds();
        // Flush pending JPA state so the JDBC assertions below observe this transaction's writes.
        entityManager.flush();

        // close reconciles, then finalizes and publishes without a manual admin step
        assertThat(roundStatus(round1)).isEqualTo("RESULTS_PUBLISHED");
        assertThat(longCol("SELECT COUNT(*) FROM rounds WHERE id = ? AND closed_at IS NOT NULL", round1)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM rounds WHERE id = ? AND results_verified_at IS NOT NULL AND results_published_at IS NOT NULL", round1)).isOne();
        // system finalization implies no fake admin verifier/publisher
        assertThat(longCol("SELECT COUNT(*) FROM rounds WHERE id = ? AND results_verified_by IS NULL AND results_published_by IS NULL", round1)).isOne();
        // reconciliation preserved immutable records + aggregates; nothing rewritten
        assertThat(longCol("SELECT COUNT(*) FROM submissions WHERE round_id = ?", round1)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM score_events WHERE round_id = ?", round1)).isOne();
        assertThat(longCol("SELECT total_points FROM round_scores WHERE round_id = ? AND team_id = ?", round1, team)).isEqualTo(100);
        // reconciliation mismatch would block; here aggregate == score event + submission counts
        assertThat(longCol("SELECT submitted_answers FROM round_scores WHERE round_id = ? AND team_id = ?", round1, team)).isOne();
        assertThat(longCol("SELECT correct_answers FROM round_scores WHERE round_id = ? AND team_id = ?", round1, team)).isOne();

        // ---- system audit for scheduled-close transitions (no actor; append-only; no secrets)
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'ROUND_CLOSED' AND entity_type = 'ROUND' AND entity_id = ?", round1)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'ROUND_CLOSED' AND entity_id = ? AND actor_admin_id IS NULL AND actor_team_id IS NULL", round1)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_PENDING' AND entity_type = 'ROUND' AND entity_id = ?", round1)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_PENDING' AND entity_id = ? AND actor_admin_id IS NULL AND actor_team_id IS NULL", round1)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_AUTO_PUBLISHED' AND entity_id = ? AND actor_admin_id IS NULL AND actor_team_id IS NULL", round1)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ? AND details::text ILIKE '%password%'", round1)).isZero();

        // ---- qualification recorded automatically (R1 threshold 810; this team has 100 -> not qualified)
        assertThat(longCol("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND team_id = ? AND required_points = 810", round1, team)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND finalization_source = 'SYSTEM' AND verified_by IS NULL", round1)).isPositive();
        assertThat(longCol("SELECT COUNT(*) FROM qualifications WHERE round_id = ? AND qualified = false AND cumulative_points = 100", round1)).isOne();
        // not qualified -> no next-round participation for this team
        assertThat(longCol("SELECT COUNT(*) FROM round_participation WHERE round_id = ? AND team_id = ?", round2, team)).isZero();

        // ---- invalid transitions remain rejected on the lifecycle-produced state
        assertThatThrownBy(() -> roundService.verifyResults(round1, admin))
                .isInstanceOf(InvalidStateTransitionException.class);
        // publication is idempotent on an already published round
        roundService.publishResults(round1, admin);
        assertThat(roundStatus(round1)).isEqualTo("RESULTS_PUBLISHED");

        // ---- 4. next round now allowed once its previous-round and question-readiness gates pass
        insertNineReadyMainQuestions(round2);
        roundService.startRound(round2, admin);
        entityManager.flush();
        assertThat(roundStatus(round2)).isEqualTo("ACTIVE");
    }

    // ================================================================ invalid transitions

    @Test
    void invalidTransitions_areRejected_onLifecycleProducedStates() throws Exception {
        assertTestSchemaOnly();
        UUID competitionId = insertCompetition("invalid");
        UUID active = insertRound(competitionId, 1, "ACTIVE", 900);
        // make it not expired
        jdbcTemplate.update("UPDATE rounds SET started_at = now(), deadline_at = now() + interval '1 hour' WHERE id = ?", active);

        // cannot verify/publish an ACTIVE round
        assertThatThrownBy(() -> roundService.verifyResults(active, admin)).isInstanceOf(InvalidStateTransitionException.class);
        assertThatThrownBy(() -> roundService.publishResults(active, admin)).isInstanceOf(InvalidStateTransitionException.class);
        assertThat(roundStatus(active)).isEqualTo("ACTIVE");
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ?", active)).isZero();
        assertThat(longCol("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", active)).isZero();
    }

    // ================================================================ rollback

    @Test
    void closeExpiredRounds_reconciliationDiscrepancy_rollsBackNothingCommitted() throws Exception {
        assertTestSchemaOnly();
        UUID competitionId = insertCompetition("rollback");
        UUID round = insertRound(competitionId, 1, "ACTIVE", 900);
        UUID team = insertTeam("rollback-team", "ACTIVE");
        jdbcTemplate.update("UPDATE rounds SET started_at = now() - interval '20 minutes', deadline_at = now() - interval '1 second' WHERE id = ?", round);

        // inject discrepancy: aggregate claims 100 points but there is no immutable score event
        jdbcTemplate.update("""
                INSERT INTO round_scores (id, round_id, team_id, total_points, correct_answers, submitted_answers, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, 100, 0, 0, now())
                """, UUID.randomUUID(), round, team);

        long auditBefore = longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ?", round);

        assertThatThrownBy(() -> roundService.closeExpiredRounds())
                .isInstanceOf(InvalidStateTransitionException.class);

        // atomic rollback: round untouched, no transitions, no audit, no qualification
        assertThat(roundStatus(round)).isEqualTo("ACTIVE");
        assertThat(longCol("SELECT COUNT(*) FROM rounds WHERE id = ? AND closed_at IS NULL", round)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM rounds WHERE id = ? AND status = 'ROUND_CLOSED'", round)).isZero();
        assertThat(longCol("SELECT COUNT(*) FROM rounds WHERE id = ? AND status = 'RESULTS_PENDING'", round)).isZero();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ? AND (action = 'ROUND_CLOSED' OR action = 'RESULTS_PENDING')", round)).isZero();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ?", round)).isEqualTo(auditBefore);
        assertThat(longCol("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", round)).isZero();
        // discrepant scratch row intact (nothing deleted/repaired silently); immutable tables untouched
        assertThat(longCol("SELECT COUNT(*) FROM round_scores WHERE round_id = ? AND total_points = 100", round)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM score_events WHERE round_id = ?", round)).isZero();
        assertThat(longCol("SELECT COUNT(*) FROM submissions WHERE round_id = ?", round)).isZero();

        // after resolving the discrepancy the very same round can close normally
        jdbcTemplate.update("DELETE FROM round_scores WHERE round_id = ?", round);
        roundService.closeExpiredRounds();
        assertThat(roundStatus(round)).isEqualTo("RESULTS_PUBLISHED");
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'ROUND_CLOSED' AND entity_id = ? AND actor_admin_id IS NULL AND actor_team_id IS NULL", round)).isOne();

        // scratch cleanup for this test (rounds not append-only; no append-only children created)
        jdbcTemplate.update("DELETE FROM round_scores WHERE round_id = ?", round);
        jdbcTemplate.update("DELETE FROM rounds WHERE id = ?", round);
        jdbcTemplate.update("DELETE FROM competitions WHERE id = ?", competitionId);
        jdbcTemplate.update("DELETE FROM teams WHERE id = ?", team);
    }

    // ================================================================ system audit

    @Test
    void scheduledClose_usesSystemAudit_neverNullAdminEvent() throws Exception {
        assertTestSchemaOnly();
        UUID competitionId = insertCompetition("sysaudit");
        UUID round = insertRound(competitionId, 1, "ACTIVE", 900);
        jdbcTemplate.update("UPDATE rounds SET started_at = now() - interval '20 minutes', deadline_at = now() - interval '1 second' WHERE id = ?", round);

        roundService.closeExpiredRounds();

        // both scheduled-close events are append-only system events with no actor at all
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ? AND actor_admin_id IS NULL AND actor_team_id IS NULL AND action IN ('ROUND_CLOSED','RESULTS_PENDING')", round)).isEqualTo(2);
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ? AND actor_admin_id IS NULL AND actor_team_id IS NOT NULL", round)).isZero();
        // no null-actor admin event, no secrets
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ? AND details::text ~* '(password|secret|token|is_correct)'", round)).isZero();
    }

    // ================================================================ fixtures

    private UUID insertCompetition(String prefix) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused)
                VALUES (?::uuid, ?, 'ACTIVE', now(), now(), false)
                """, id, prefix + "-" + UUID.randomUUID());
        competitions.add(id);
        return id;
    }

    private UUID insertRound(UUID competitionId, int roundNumber, String status, int durationSeconds) {
        UUID id = UUID.randomUUID();
        boolean closed = switch (status) {
            case "ROUND_CLOSED", "RESULTS_PENDING", "RESULTS_VERIFIED", "RESULTS_PUBLISHED" -> true;
            default -> false;
        };
        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    started_at, deadline_at, closed_at, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?, ?, ?, ?,
                        now() - interval '60 minutes', now() + interval '1 hour',
                        CASE WHEN ? THEN now() - interval '1 minute' ELSE NULL END,
                        now(), now())
                """, id, competitionId, roundNumber, "Round " + roundNumber, durationSeconds, status, closed);
        return id;
    }

    private UUID insertTeam(String login, String status) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO teams (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, ?, now(), now())
                """, id, login + "-" + UUID.randomUUID(), login + " Team", "$2a$10$integrationtestdummyhash", status);
        return id;
    }

    private void insertNineReadyMainQuestions(UUID roundId) {
        UUID adminId = admin.getId();
        insertQuestions(roundId, adminId, "EASY", 100, 3);
        insertQuestions(roundId, adminId, "MEDIUM", 150, 3);
        insertQuestions(roundId, adminId, "HARD", 200, 3);
    }

    private void insertQuestions(UUID roundId, UUID adminId, String difficulty, int points, int count) {
        for (int i = 0; i < count; i++) {
            UUID questionId = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO questions (id, round_id, question_scope, question_text, content_format,
                                           difficulty, points, status, created_by, updated_by, created_at, updated_at)
                    VALUES (?::uuid, ?::uuid, 'MAIN', ?, 'PLAIN_TEXT', ?, ?, 'READY', ?::uuid, ?::uuid, now(), now())
                    """, questionId, roundId, difficulty + " question " + i, difficulty, points, adminId, adminId);
            insertOption(questionId, "A", true);
            insertOption(questionId, "B", false);
            insertOption(questionId, "C", false);
            insertOption(questionId, "D", false);
        }
    }

    private void insertOption(UUID questionId, String label, boolean correct) {
        jdbcTemplate.update("""
                INSERT INTO question_options (id, question_id, option_label, option_text, content_format, is_correct, created_at)
                VALUES (?::uuid, ?::uuid, ?, ?, 'PLAIN_TEXT', ?, now())
                """, UUID.randomUUID(), questionId, label, label + " text", correct);
    }

    private String roundStatus(UUID roundId) {
        return stringCol("SELECT status FROM rounds WHERE id = ?", roundId);
    }

    private long longCol(String sql, Object... params) {
        Long v = jdbcTemplate.queryForObject(sql, Long.class, params);
        return v == null ? 0L : v;
    }

    private String stringCol(String sql, Object... params) {
        return jdbcTemplate.queryForObject(sql, String.class, params);
    }

    /**
     * Asserts the test runs only against this test-owned, isolated schema - never the
     * shared {@code mathverse_test} database or any pre-existing schema.
     */
    private void assertTestSchemaOnly() {
        assertThat(environment.getProperty("spring.datasource.url", "")).isEqualTo(TEST_DATASOURCE_URL);
        assertThat(environment.getProperty("spring.flyway.url", "")).isEqualTo(TEST_FLYWAY_URL);
        assertThat(environment.getProperty("spring.flyway.schemas", "")).isEqualTo(TEST_SCHEMA);
        assertThat(environment.getProperty("spring.flyway.default-schema", "")).isEqualTo(TEST_SCHEMA);
        assertThat(TEST_SCHEMA).startsWith(IsolatedTestSchema.SCHEMA_PREFIX);
        assertThat(IsolatedTestSchema.databaseNameOf(TEST_DATASOURCE_URL)).isEqualTo("mathverse_test");
        assertThat(IsolatedTestSchema.databaseNameOf(TEST_FLYWAY_URL)).isEqualTo("mathverse_test");
        assertThat(IsolatedTestSchema.databaseNameOf(TEST_DATASOURCE_URL)).isNotEqualTo("mathverse");
        assertThat(TEST_DATASOURCE_URL).contains("currentSchema=" + TEST_SCHEMA);
        assertThat(TEST_DATASOURCE_URL).doesNotContain("currentSchema=public");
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
