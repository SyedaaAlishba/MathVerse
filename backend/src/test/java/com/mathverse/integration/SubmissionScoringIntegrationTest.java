package com.mathverse.integration;

import com.mathverse.submission.SubmissionResult;
import com.mathverse.submission.SubmissionService;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-PostgreSQL verification of submission scoring.
 *
 * <p>Covers, on the real database (Flyway V1â€“V15 schema, triggers included):
 * <ul>
 *   <li>a correct submission creates exactly one {@code score_events} row and updates the
 *       {@code round_scores} aggregate (Easy 100 / Medium 150 / Hard 200);</li>
 *   <li>an incorrect submission scores 0, creates no {@code score_events} row, and only
 *       increments {@code submitted_answers};</li>
 *   <li>duplicate submissions never create a second submission, score event, or score
 *       increment (DB unique constraint {@code uq_submissions_team_question} plus the
 *       transactional advisory lock);</li>
 *   <li>concurrent duplicate submissions resolve to exactly one submission, one score
 *       event, and one score increment.</li>
 * </ul>
 *
 * Gated on {@code TEST_DB_PASSWORD} like the other DB integration tests; skipped when it
 * is unset.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class SubmissionScoringIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";

    @Autowired
    private SubmissionService submissionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() throws java.sql.SQLException {
        assertTestDatabaseOnly();
    }

    @AfterEach
    void tearDown() throws java.sql.SQLException {
        // Append-only tables (submissions, score_events, audit_logs) are protected by the
        // V12 BEFORE UPDATE OR DELETE immutability triggers and the V13 TRUNCATE triggers,
        // so test-created immutable records can never be deleted by design. Those triggers
        // are production code and are intentionally left untouched.
        //
        // Fixture rows use random UUIDs per invocation, so tests never overlap and nothing
        // needs to be cleaned up. Committed scoring rows (submissions/score_events/
        // round_scores) are append-only by design and are never deleted â€” this mirrors the
        // convention in AuthLoginIntegrationTest, where immutable append-only rows are
        // explicitly never deleted.
        assertTestDatabaseOnly();
    }

    @Test
    void correctEasyAnswer_createsOneScoreEventAndRoundScoreRow() {
        Fixture f = insertFixture("easy-", "EASY", 100);

        SubmissionResult result = submissionService.acceptSubmission(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());
        assertThat(result.alreadyAccepted()).isFalse();

        assertThat(count("SELECT COUNT(*) FROM submissions WHERE team_id = ? AND question_id = ?",
                f.teamId(), f.questionId())).isOne();
        assertThat(points("SELECT points_awarded FROM submissions WHERE team_id = ? AND question_id = ?",
                f.teamId(), f.questionId())).isEqualTo(100);

        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id = ?", f.teamId())).isOne();
        assertThat(points("SELECT points_awarded FROM score_events WHERE team_id = ?", f.teamId())).isEqualTo(100);

        assertThat(points("SELECT total_points FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isEqualTo(100);
        assertThat(points("SELECT correct_answers FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isEqualTo(1);
        assertThat(points("SELECT submitted_answers FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isEqualTo(1);
    }

    @Test
    void correctMediumAnswer_150PointsAndCorrectHardAnswer_200Points() {
        Fixture medium = insertFixture("medium-", "MEDIUM", 150);
        Fixture hard = insertFixture("hard-", "HARD", 200);

        submissionService.acceptSubmission(medium.teamId(), medium.roundId(), medium.questionId(), medium.correctOptionId());
        submissionService.acceptSubmission(hard.teamId(), hard.roundId(), hard.questionId(), hard.correctOptionId());

        assertThat(points("SELECT points_awarded FROM submissions WHERE team_id = ? AND question_id = ?",
                medium.teamId(), medium.questionId())).isEqualTo(150);
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id = ?", medium.teamId())).isOne();
        assertThat(points("SELECT total_points FROM round_scores WHERE team_id = ? AND round_id = ?",
                medium.teamId(), medium.roundId())).isEqualTo(150);

        assertThat(points("SELECT points_awarded FROM submissions WHERE team_id = ? AND question_id = ?",
                hard.teamId(), hard.questionId())).isEqualTo(200);
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id = ?", hard.teamId())).isOne();
        assertThat(points("SELECT total_points FROM round_scores WHERE team_id = ? AND round_id = ?",
                hard.teamId(), hard.roundId())).isEqualTo(200);
    }

    @Test
    void incorrectAnswer_zeroPointsAndNoScoreEvent() {
        Fixture f = insertFixture("wrong-", "MEDIUM", 150);

        SubmissionResult result = submissionService.acceptSubmission(f.teamId(), f.roundId(), f.questionId(), f.wrongOptionId());
        assertThat(result.alreadyAccepted()).isFalse();

        assertThat(count("SELECT COUNT(*) FROM submissions WHERE team_id = ? AND question_id = ?",
                f.teamId(), f.questionId())).isOne();
        assertThat(points("SELECT points_awarded FROM submissions WHERE team_id = ? AND question_id = ?",
                f.teamId(), f.questionId())).isZero();

        // Incorrect answers never produce a score event (trigger trg_score_events_validate_insert)
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id = ?", f.teamId())).isZero();

        // Round score: submitted but not correct, zero points
        assertThat(points("SELECT total_points FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isZero();
        assertThat(points("SELECT correct_answers FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isZero();
        assertThat(points("SELECT submitted_answers FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isOne();
    }

    @Test
    void duplicateSubmission_neverCreatesDuplicateScoreEventOrDoubleIncrement() {
        Fixture f = insertFixture("dup-", "EASY", 100);

        submissionService.acceptSubmission(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());
        SubmissionResult duplicate = submissionService.acceptSubmission(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());
        assertThat(duplicate.alreadyAccepted()).isTrue();

        assertThat(count("SELECT COUNT(*) FROM submissions WHERE team_id = ? AND question_id = ?",
                f.teamId(), f.questionId())).isOne();
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id = ?", f.teamId())).isOne();
        assertThat(points("SELECT total_points FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isEqualTo(100);
        assertThat(points("SELECT correct_answers FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isEqualTo(1);
        assertThat(points("SELECT submitted_answers FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isOne();
    }

    @Test
    void concurrentDuplicateSubmissions_exactlyOneScoreEventAndIncrement() throws InterruptedException {
        Fixture f = insertFixture("conc-", "HARD", 200);

        int threads = 10;
        CountDownLatch latch = new CountDownLatch(threads);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < threads; i++) {
            executor.execute(() -> {
                try {
                    submissionService.acceptSubmission(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());
                } catch (Throwable t) {
                    failures.add(t);
                } finally {
                    latch.countDown();
                }
            });
        }

        assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        executor.shutdown();
        assertThat(failures).isEmpty();

        assertThat(count("SELECT COUNT(*) FROM submissions WHERE team_id = ? AND question_id = ?",
                f.teamId(), f.questionId())).as("exactly one submission despite concurrent duplicates").isOne();
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id = ?", f.teamId())).as("exactly one score event").isOne();
        assertThat(points("SELECT total_points FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isEqualTo(200);
        assertThat(points("SELECT correct_answers FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isEqualTo(1);
        assertThat(points("SELECT submitted_answers FROM round_scores WHERE team_id = ? AND round_id = ?",
                f.teamId(), f.roundId())).isEqualTo(1);
    }

    // ---------------------------------------------------------------- fixtures

    private record Fixture(UUID competitionId, UUID teamId, UUID roundId, UUID questionId,
                           UUID correctOptionId, UUID wrongOptionId) {
    }

    private Fixture insertFixture(String marker, String difficulty, int points) {
        String id = marker + UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID correctOptionId = UUID.randomUUID();
        UUID wrongOptionId = UUID.randomUUID();
        // Ensure exactly one ACTIVE admin exists for fixture question creation
        if (jdbcTemplate.queryForObject("SELECT COUNT(*) FROM admin_users WHERE status = 'ACTIVE'", Long.class) == 0) {
            jdbcTemplate.update("""
                    INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'ACTIVE', now(), now())
                    """, UUID.randomUUID(), "test-seeded-admin", "$2a$10$integrationtestdummyhash", "Test Seeded Admin");
        }
        UUID adminId = jdbcTemplate.queryForObject(
                "SELECT id FROM admin_users WHERE status = 'ACTIVE' ORDER BY id LIMIT 1", UUID.class);

        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at)
                VALUES (?::uuid, ?, 'ACTIVE', now(), now())
                """, competitionId, id + "-competition");

        jdbcTemplate.update("""
                INSERT INTO teams (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, 'ACTIVE', now(), now())
                """, teamId, id + "-team", id + " Team", "$2a$10$integrationtestdummyhash");

        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    started_at, deadline_at, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, 1, ?, 600, 'ACTIVE', now() - interval '10 minutes',
                        now() + interval '60 minutes', now(), now())
                """, roundId, competitionId, id + "-round");

        jdbcTemplate.update("""
                INSERT INTO questions (id, round_id, question_scope, question_text, content_format, difficulty, points,
                                       status, created_by, updated_by, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, 'MAIN', ?, 'PLAIN_TEXT', ?, ?, 'PUBLISHED', ?::uuid, ?::uuid, now(), now())
                """, questionId, roundId, id + "-question", difficulty, points, adminId, adminId);

        jdbcTemplate.update("""
                INSERT INTO question_options (id, question_id, option_label, option_text, content_format, is_correct, created_at)
                VALUES (?::uuid, ?::uuid, 'A', ?, 'PLAIN_TEXT', true, now())
                """, correctOptionId, questionId, id + "-option-a");
        jdbcTemplate.update("""
                INSERT INTO question_options (id, question_id, option_label, option_text, content_format, is_correct, created_at)
                VALUES (?::uuid, ?::uuid, 'B', ?, 'PLAIN_TEXT', false, now())
                """, wrongOptionId, questionId, id + "-option-b");

        jdbcTemplate.update("""
                INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, 'ELIGIBLE', now(), now())
                """, UUID.randomUUID(), roundId, teamId);

        return new Fixture(competitionId, teamId, roundId, questionId, correctOptionId, wrongOptionId);
    }

    // ---------------------------------------------------------------- helpers

    private long count(String sql, Object... params) {
        return jdbcTemplate.queryForObject(sql, Long.class, params);
    }

    private Integer points(String sql, Object... params) {
        return jdbcTemplate.queryForObject(sql, Integer.class, params);
    }

    private void assertTestDatabaseOnly() throws java.sql.SQLException {
        try (var connection = jdbcTemplate.getDataSource().getConnection()) {
            String dataSourceUrl = connection.getMetaData().getURL();
            assertThat(dataSourceUrl)
                .as("integration tests must run against mathverse_test only, never the dev database")
                .isEqualTo(TEST_DATASOURCE_URL);
        }
    }

}
