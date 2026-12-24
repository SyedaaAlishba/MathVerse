package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.round.RoundService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-PostgreSQL verification of results verification/publication on {@link RoundService}.
 *
 * <p>Covers, on the real database (Flyway schema incl. V16, constraints + triggers active):
 * <ul>
 *   <li>RESULTS_PENDING -> RESULTS_VERIFIED -> RESULTS_PUBLISHED transitions;</li>
 *   <li>only an ACTIVE authorized admin may verify/publish;</li>
 *   <li>verifier/publisher admin ids + timestamps persisted;</li>
 *   <li>append-only audit events RESULTS_VERIFIED / RESULTS_PUBLISHED written in-transaction;</li>
 *   <li>retry/idempotency: repeated calls are no-ops, no duplicate audit or qualification;</li>
 *   <li>invalid-transition protection + atomicity on score discrepancy;</li>
 *   <li>next round blocked until previous round is RESULTS_PUBLISHED.</li>
 * </ul>
 * No triggers are disabled; no constraints weakened; append-only records are never
 * deleted; fixtures use random UUIDs per invocation and are cleaned up; the single
 * seeded admin is reused (never created/modified) and no extra admin is left behind.
 * Gated on {@code TEST_DB_PASSWORD}.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class ResultsVerificationIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";
    private static final String TEMP_ADMIN_PREFIX = "ResultsVerificationIT::temp-admin";

    @Autowired private RoundService roundService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private AdminUser admin;
    private final List<UUID> competitions = new ArrayList<>();
    private final List<UUID> tempAdmins = new ArrayList<>();
    private final List<UUID> tempTeams = new ArrayList<>();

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
        // Remove everything this test created; append-only audit/submission/score_event rows are
        // never touched. Rounds are removed after qualification/participation/score children.
        for (UUID competitionId : competitions) {
            jdbcTemplate.update("DELETE FROM qualifications WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = ?)", competitionId);
            jdbcTemplate.update("DELETE FROM round_participation WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = ?)", competitionId);
            jdbcTemplate.update("DELETE FROM round_scores WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = ?)", competitionId);
            jdbcTemplate.update("DELETE FROM round_questions WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = ?)", competitionId);
            jdbcTemplate.update("""
                    DELETE FROM question_options
                     WHERE question_id IN (
                         SELECT id FROM questions
                          WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = ?)
                     )
                    """, competitionId);
            jdbcTemplate.update("DELETE FROM questions WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = ?)", competitionId);
            jdbcTemplate.update("DELETE FROM rounds WHERE competition_id = ?", competitionId);
            jdbcTemplate.update("DELETE FROM competitions WHERE id = ?", competitionId);
        }
        for (UUID teamId : tempTeams) {
            jdbcTemplate.update("DELETE FROM teams WHERE id = ?", teamId);
        }
        for (UUID adminId : tempAdmins) {
            jdbcTemplate.update("DELETE FROM admin_users WHERE id = ?", adminId);
        }
    }

    // ------------------------------------------------------------------ transitions

    @Test
    void verifyThenPublish_resultsPendingToVerifiedToPublished_persistsActorsTimestampsAudit() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("results-flow");
        UUID round1 = insertRound(competitionId, 1, "RESULTS_PENDING");
        insertRound(competitionId, 2, "READY");
        UUID adminId = admin.getId();

        // verification
        roundService.verifyResults(round1, admin);
        assertThat(roundStatus(round1)).isEqualTo("RESULTS_VERIFIED");
        assertThat(longCol("SELECT COUNT(*) FROM rounds WHERE id = ? AND results_verified_at IS NOT NULL", round1)).isOne();
        assertThat(stringCol("SELECT results_verified_by::text FROM rounds WHERE id = ?", round1)).isEqualTo(adminId.toString());
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_VERIFIED' AND entity_id = ?", round1)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_VERIFIED' AND entity_id = ? AND actor_admin_id = ?", round1, adminId)).isOne();

        // publication
        roundService.publishResults(round1, admin);
        assertThat(roundStatus(round1)).isEqualTo("RESULTS_PUBLISHED");
        assertThat(longCol("SELECT COUNT(*) FROM rounds WHERE id = ? AND results_published_at IS NOT NULL", round1)).isOne();
        assertThat(stringCol("SELECT results_published_by::text FROM rounds WHERE id = ?", round1)).isEqualTo(adminId.toString());
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_PUBLISHED' AND entity_id = ?", round1)).isOne();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_PUBLISHED' AND entity_id = ? AND actor_admin_id = ?", round1, adminId)).isOne();

        // no audit secrets/credentials
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ? AND details::text ILIKE '%password%'", round1)).isZero();
    }

    // ------------------------------------------------------------------ idempotency / retries

    @Test
    void repeatedVerifyAndPublish_areIdempotentNoOps_noDuplicateSideEffects() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("results-idempotent");
        UUID round1 = insertRound(competitionId, 1, "RESULTS_PENDING");

        roundService.verifyResults(round1, admin);
        long verifiedAuditAfterFirst = longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_VERIFIED' AND entity_id = ?", round1);
        long qualificationsAfterFirst = longCol("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", round1);

        // retry verification
        roundService.verifyResults(round1, admin);
        assertThat(roundStatus(round1)).isEqualTo("RESULTS_VERIFIED");
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_VERIFIED' AND entity_id = ?", round1)).isEqualTo(verifiedAuditAfterFirst);
        assertThat(longCol("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", round1)).isEqualTo(qualificationsAfterFirst);

        roundService.publishResults(round1, admin);
        long publishedAuditAfterFirst = longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_PUBLISHED' AND entity_id = ?", round1);

        // retry publication
        roundService.publishResults(round1, admin);
        assertThat(roundStatus(round1)).isEqualTo("RESULTS_PUBLISHED");
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_PUBLISHED' AND entity_id = ?", round1)).isEqualTo(publishedAuditAfterFirst);
    }

    // ------------------------------------------------------------------ invalid transitions

    @Test
    void invalidTransitions_areRejectedSafely() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("results-invalid");

        // verify requires RESULTS_PENDING
        UUID closed = insertRound(competitionId, 1, "ROUND_CLOSED");
        assertThatThrownBy(() -> roundService.verifyResults(closed, admin))
                .isInstanceOf(InvalidStateTransitionException.class);
        assertThat(roundStatus(closed)).isEqualTo("ROUND_CLOSED");
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE entity_id = ?", closed)).isZero();

        // publish requires RESULTS_VERIFIED; cannot publish a pending round
        UUID pending = insertRound(competitionId, 2, "RESULTS_PENDING");
        assertThatThrownBy(() -> roundService.publishResults(pending, admin))
                .isInstanceOf(InvalidStateTransitionException.class);
        assertThat(roundStatus(pending)).isEqualTo("RESULTS_PENDING");

        // cannot publish before verification
        UUID pendingR1 = insertRound(competitionId, 3, "RESULTS_PENDING");
        assertThatThrownBy(() -> roundService.publishResults(pendingR1, admin))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    // ------------------------------------------------------------------ discrepancy blocks verification (atomic)

    @Test
    void verifyResults_blocksOnScoreDiscrepancy_andCommitsNothing() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("results-discrepancy");
        UUID round1 = insertRound(competitionId, 1, "RESULTS_PENDING");
        UUID team = insertTeam("discrep-team", "ACTIVE");

        // round_scores aggregate claims 100 points but there is no immutable score event
        jdbcTemplate.update("""
                INSERT INTO round_scores (id, round_id, team_id, total_points, correct_answers, submitted_answers, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, 100, 0, 0, now())
                """, UUID.randomUUID(), round1, team);

        assertThatThrownBy(() -> roundService.verifyResults(round1, admin))
                .isInstanceOf(InvalidStateTransitionException.class);

        // atomic: nothing committed
        assertThat(roundStatus(round1)).isEqualTo("RESULTS_PENDING");
        assertThat(longCol("SELECT COUNT(*) FROM rounds WHERE id = ? AND results_verified_at IS NOT NULL", round1)).isZero();
        assertThat(longCol("SELECT COUNT(*) FROM qualifications WHERE round_id = ?", round1)).isZero();
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE action = 'RESULTS_VERIFIED' AND entity_id = ?", round1)).isZero();
        // immutable records preserved, not deleted
        assertThat(longCol("SELECT COUNT(*) FROM round_scores WHERE round_id = ?", round1)).isOne();

        // clean our own scratch rows for this test (round_scores is operational, not append-only)
        jdbcTemplate.update("DELETE FROM round_scores WHERE round_id = ?", round1);
    }

    // ------------------------------------------------------------------ authorization

    @Test
    void onlyActiveAuthorizedAdmin_mayVerifyAndPublish() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("results-auth");

        AdminUser inactive = insertTempAdmin(AdminUserStatus.INACTIVE);
        AdminUser locked = insertTempAdmin(AdminUserStatus.LOCKED);

        // inactive admin cannot verify
        UUID pendingV = insertRound(competitionId, 1, "RESULTS_PENDING");
        assertThatThrownBy(() -> roundService.verifyResults(pendingV, inactive))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThat(roundStatus(pendingV)).isEqualTo("RESULTS_PENDING");

        // locked admin cannot verify
        UUID pendingL = insertRound(competitionId, 2, "RESULTS_PENDING");
        assertThatThrownBy(() -> roundService.verifyResults(pendingL, locked))
                .isInstanceOf(ForbiddenOperationException.class);

        // null admin cannot verify
        UUID pendingN = insertRound(competitionId, 3, "RESULTS_PENDING");
        assertThatThrownBy(() -> roundService.verifyResults(pendingN, null))
                .isInstanceOf(ForbiddenOperationException.class);

        // inactive admin cannot publish a verified round
        UUID verified = insertRound(competitionId, 4, "RESULTS_PENDING");
        roundService.verifyResults(verified, admin);
        assertThatThrownBy(() -> roundService.publishResults(verified, inactive))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThat(roundStatus(verified)).isEqualTo("RESULTS_VERIFIED");

        // no authorization failure leaves audit trail for the blocked actor
        assertThat(longCol("SELECT COUNT(*) FROM audit_logs WHERE actor_admin_id = ?", inactive.getId())).isZero();
    }

    // ------------------------------------------------------------------ round progression

    @Test
    void nextRound_blockedUntilPreviousRoundResultsPublished() throws Exception {
        assertTestDatabaseOnly();
        UUID competitionId = insertCompetition("results-progression");
        UUID round1 = insertRound(competitionId, 1, "RESULTS_PENDING");
        UUID round2 = insertRound(competitionId, 2, "READY");

        // not yet published -> next round blocked
        assertThatThrownBy(() -> roundService.startRound(round2, admin))
                .isInstanceOf(InvalidStateTransitionException.class);

        // verified but not published -> still blocked
        roundService.verifyResults(round1, admin);
        assertThatThrownBy(() -> roundService.startRound(round2, admin))
                .isInstanceOf(InvalidStateTransitionException.class);

        // after publication -> progression gate passes once all start requirements, including 9 READY questions, are met
        roundService.publishResults(round1, admin);
        insertNineReadyMainQuestions(round2);
        roundService.startRound(round2, admin);
        assertThat(roundStatus(round2)).isEqualTo("ACTIVE");
    }

    // ------------------------------------------------------------------ fixtures

    private UUID insertCompetition(String prefix) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused)
                VALUES (?::uuid, ?, 'ACTIVE', now(), now(), false)
                """, id, prefix + "-" + UUID.randomUUID());
        competitions.add(id);
        return id;
    }

    private UUID insertRound(UUID competitionId, int roundNumber, String status) {
        UUID id = UUID.randomUUID();
        // Exact mandated durations: R1=900s, R2=1500s, R3=1500s, R4=900s.
        int durationSeconds = (roundNumber == 2 || roundNumber == 3) ? 1500 : 900;
        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    started_at, deadline_at, closed_at, results_verified_at, results_published_at,
                                    created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?, ?, ?, ?,
                        now() - interval '60 minutes', now() - interval '1 minute', now() - interval '1 minute',
                        CASE WHEN ? IN ('RESULTS_VERIFIED','RESULTS_PUBLISHED') THEN now() - interval '1 minute' ELSE NULL END,
                        CASE WHEN ? = 'RESULTS_PUBLISHED' THEN now() - interval '1 minute' ELSE NULL END,
                        now(), now())
                """, id, competitionId, roundNumber, "Round " + roundNumber, durationSeconds, status, status, status);
        return id;
    }

    private void insertNineReadyMainQuestions(UUID roundId) {
        insertReadyQuestions(roundId, "EASY", 100, 3);
        insertReadyQuestions(roundId, "MEDIUM", 150, 3);
        insertReadyQuestions(roundId, "HARD", 200, 3);
    }

    private void insertReadyQuestions(UUID roundId, String difficulty, int points, int count) {
        for (int i = 0; i < count; i++) {
            UUID questionId = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO questions (id, round_id, question_scope, question_text, content_format,
                                           difficulty, points, status, created_at, updated_at)
                    VALUES (?::uuid, ?::uuid, 'MAIN', ?, 'PLAIN_TEXT', ?, ?, 'READY', now(), now())
                    """, questionId, roundId, difficulty + " question " + i, difficulty, points);
            insertQuestionOption(questionId, "A", true);
            insertQuestionOption(questionId, "B", false);
            insertQuestionOption(questionId, "C", false);
            insertQuestionOption(questionId, "D", false);
        }
    }

    private void insertQuestionOption(UUID questionId, String label, boolean correct) {
        jdbcTemplate.update("""
                INSERT INTO question_options (id, question_id, option_label, option_text, content_format,
                                              is_correct, created_at)
                VALUES (?::uuid, ?::uuid, ?, ?, 'PLAIN_TEXT', ?, now())
                """, UUID.randomUUID(), questionId, label, label + " text", correct);
    }

    private UUID insertTeam(String login, String status) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO teams (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, ?, now(), now())
                """, id, login + "-" + UUID.randomUUID(), login + " Team", "$2a$10$integrationtestdummyhash", status);
        tempTeams.add(id);
        return id;
    }

    private AdminUser insertTempAdmin(AdminUserStatus status) {
        AdminUser temp = newAdmin();
        temp.setUsername(TEMP_ADMIN_PREFIX + "-" + UUID.randomUUID());
        temp.setPasswordHash("$2a$10$integrationtestdummyhash");
        temp.setDisplayName("temp");
        temp.setStatus(status);
        temp.setCreatedAt(Instant.now());
        temp.setUpdatedAt(Instant.now());
        AdminUser saved = adminUserRepository.save(temp);
        tempAdmins.add(saved.getId());
        return saved;
    }

    private static AdminUser newAdmin() {
        try {
            var ctor = AdminUser.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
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

    private void assertTestDatabaseOnly() throws java.sql.SQLException {
        try (var connection = jdbcTemplate.getDataSource().getConnection()) {
            String dataSourceUrl = connection.getMetaData().getURL();
            assertThat(dataSourceUrl)
                    .as("integration tests must run against mathverse_test only, never the dev database")
                    .isEqualTo(TEST_DATASOURCE_URL);
        }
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
