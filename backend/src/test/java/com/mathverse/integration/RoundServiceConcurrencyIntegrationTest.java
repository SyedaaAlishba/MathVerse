package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.common.ConflictException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.round.RoundService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-PostgreSQL concurrency verification for the admin round lifecycle operations
 * ({@code startRound}, {@code pauseRound}, {@code resumeRound}, {@code adjustRoundTimer}).
 *
 * <p>Each operation takes the transactional round advisory lock first, then the
 * {@code PESSIMISTIC_WRITE} round row lock, and revalidates round/competition state against
 * the freshly locked row. This test proves duplicate lifecycle requests are executed exactly
 * once, conflicting timer adjustments do not lose updates, and an admin pause racing the
 * automatic round closer ends in one consistent state.
 *
 * <p>Gated on {@code TEST_DB_PASSWORD}; runs against a freshly migrated, test-owned isolated
 * schema; no pre-existing records are read, modified, or removed. The test-created schema
 * (only) is dropped on teardown.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RoundServiceConcurrencyIntegrationTest {

    /** Unique test-owned empty schema; nothing pre-existing is read, modified, or removed. */
    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("round_lifecycle_concurrency");
    private static final String TEST_DATASOURCE_URL = IsolatedTestSchema.testJdbcUrl(TEST_SCHEMA);
    private static final String TEST_FLYWAY_URL = IsolatedTestSchema.adminJdbcUrl();
    private static final int THREADS = 8;

    @Autowired private RoundService roundService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private org.springframework.core.env.Environment environment;

    @DynamicPropertySource
    static void registerIsolatedSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
    }

    @AfterAll
    static void dropIsolatedSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    // ------------------------------------------------------- duplicate start

    @Test
    void duplicateStartRound_startsAndPublishesExactlyOnce() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdmin();
        UUID competitionId = insertCompetition("round-start");
        UUID roundId = insertRound(competitionId, 1, "READY", null);
        insertNineReadyMainQuestions(roundId);

        int successes = runConcurrently(THREADS, () -> roundService.startRound(roundId, admin));

        assertThat(successes).isEqualTo(1); // duplicate starts are rejected by the recheck under lock
        assertThat(roundStatus(roundId)).isEqualTo("ACTIVE");
        assertThat(count("SELECT COUNT(*) FROM rounds WHERE id=? AND started_at IS NOT NULL AND deadline_at IS NOT NULL",
                roundId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='ROUND_STARTED'", roundId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='QUESTION_PUBLISHED'", roundId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM questions WHERE round_id=? AND status='PUBLISHED'", roundId)).isEqualTo(9);
    }

    // ---------------------------------------------- duplicate pause / resume

    @Test
    void duplicatePauseThenResume_applyExactlyOnceAndPreserveTimer() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdmin();
        UUID competitionId = insertCompetition("round-pause-resume");
        Instant originalDeadline = Instant.now().plusSeconds(600).truncatedTo(ChronoUnit.MICROS);
        UUID roundId = insertRound(competitionId, 1, "ACTIVE", originalDeadline);

        int pauseSuccesses = runConcurrently(THREADS, () -> roundService.pauseRound(roundId, admin));

        assertThat(pauseSuccesses).isEqualTo(1); // duplicate pauses are rejected
        assertThat(roundStatus(roundId)).isEqualTo("PAUSED");
        assertThat(globalPaused(competitionId)).isTrue();
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='GLOBAL_PAUSE_EXECUTED'",
                roundId)).isOne();
        int remaining = jdbcTemplate.queryForObject(
                "SELECT remaining_seconds_at_pause FROM rounds WHERE id=?", Integer.class, roundId);
        assertThat(remaining).isBetween(590, 600);

        Instant beforeResume = Instant.now();
        int resumeSuccesses = runConcurrently(THREADS, () -> roundService.resumeRound(roundId, admin));
        Instant afterResume = Instant.now();

        assertThat(resumeSuccesses).isEqualTo(1); // duplicate resumes are rejected
        assertThat(roundStatus(roundId)).isEqualTo("ACTIVE");
        assertThat(globalPaused(competitionId)).isFalse();
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='GLOBAL_RESUME_EXECUTED'",
                roundId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM rounds WHERE id=? AND remaining_seconds_at_pause IS NULL", roundId)).isOne();
        Instant restoredDeadline = jdbcTemplate.queryForObject(
                "SELECT deadline_at FROM rounds WHERE id=?", (rs, rowNum) -> rs.getTimestamp("deadline_at").toInstant(), roundId);
        assertThat(restoredDeadline).isBetween(
                beforeResume.plusSeconds(remaining), afterResume.plusSeconds(remaining));
    }

    // --------------------------------------------- conflicting adjustments

    @Test
    void concurrentTimerAdjustments_serializeWithoutLostUpdate() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdmin();
        UUID competitionId = insertCompetition("round-adjust");
        Instant originalDeadline = Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
        UUID roundId = insertRound(competitionId, 4, "ACTIVE", originalDeadline);

        int successes = runConcurrently(THREADS, () ->
                roundService.adjustRoundTimer(roundId, 10, "concurrent adjustment", admin));

        assertThat(successes).isEqualTo(THREADS); // every serialized adjustment applies
        Instant finalDeadline = jdbcTemplate.queryForObject(
                "SELECT deadline_at FROM rounds WHERE id=?", (rs, rowNum) -> rs.getTimestamp("deadline_at").toInstant(), roundId);
        assertThat(finalDeadline).isEqualTo(originalDeadline.plusSeconds(10L * THREADS));
        assertThat(count("SELECT COUNT(*) FROM rounds WHERE id=? AND status='ACTIVE'", roundId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='ROUND_TIMER_ADJUSTED'",
                roundId)).isEqualTo(THREADS);
    }

    // -------------------------------- pause racing automatic round closure

    @Test
    void pauseRacingAutomaticClose_endsInOneConsistentOutcome() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdmin();
        UUID competitionId = insertCompetition("round-pause-close-race");
        UUID roundId = insertRound(competitionId, 4, "ACTIVE", Instant.now().minusSeconds(5));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();
        try {
            executor.submit(() -> {
                ready.countDown();
                try {
                    if (start.await(5, TimeUnit.SECONDS)) {
                        roundService.pauseRound(roundId, admin);
                    }
                } catch (Throwable ex) {
                    if (ex instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    if (!isExpectedRejection(ex)) {
                        unexpected.add(ex);
                    }
                } finally {
                    done.countDown();
                }
            });
            executor.submit(() -> {
                ready.countDown();
                try {
                    if (start.await(5, TimeUnit.SECONDS)) {
                        roundService.closeExpiredRounds();
                    }
                } catch (Throwable ex) {
                    if (ex instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    unexpected.add(ex);
                } finally {
                    done.countDown();
                }
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(unexpected).as("unexpected concurrent pause/close failures").isEmpty();

        String status = roundStatus(roundId);
        if ("PAUSED".equals(status)) {
            // Pause won: the closer must skip the now-paused round.
            assertThat(globalPaused(competitionId)).isTrue();
            assertThat(count("SELECT COUNT(*) FROM rounds WHERE id=? AND closed_at IS NULL", roundId)).isOne();
            assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='GLOBAL_PAUSE_EXECUTED'",
                    roundId)).isOne();
            assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='ROUND_CLOSED'", roundId)).isZero();
        } else {
            // Close won: the pause must revalidate under the lock and reject the non-ACTIVE round.
            assertThat(status).isEqualTo("RESULTS_PUBLISHED");
            assertThat(globalPaused(competitionId)).isFalse();
            assertThat(count("SELECT COUNT(*) FROM rounds WHERE id=? AND closed_at IS NOT NULL", roundId)).isOne();
            assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='GLOBAL_PAUSE_EXECUTED'",
                    roundId)).isZero();
            assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='ROUND_CLOSED'", roundId)).isOne();
        }
    }

    // =============================================================== helpers

    private AdminUser activeAdmin() {
        UUID adminId = UUID.randomUUID();
        String tag = "RSC-" + UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at) "
                        + "VALUES (?,?,?,?, 'ACTIVE', now(), now())",
                adminId, tag + "-admin", "not-a-real-hash", "Round Concurrency Test Admin");
        return adminUserRepository.findById(adminId).orElseThrow();
    }

    private UUID insertCompetition(String marker) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused)
                VALUES (?::uuid, ?, 'ACTIVE', now(), now(), false)
                """, id, marker + "-" + UUID.randomUUID());
        return id;
    }

    private UUID insertRound(UUID competitionId, int roundNumber, String status, Instant deadlineAt) {
        UUID id = UUID.randomUUID();
        Instant startedAt = "ACTIVE".equals(status) && deadlineAt != null
                ? deadlineAt.minusSeconds(900)
                : null;
        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    started_at, deadline_at, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?, ?, 900, ?, ?, ?, now(), now())
                """, id, competitionId, roundNumber, "Round " + roundNumber, status,
                startedAt == null ? null : java.sql.Timestamp.from(startedAt),
                deadlineAt == null ? null : java.sql.Timestamp.from(deadlineAt));
        return id;
    }

    private void insertNineReadyMainQuestions(UUID roundId) {
        String[] difficulties = new String[9];
        int[] points = new int[9];
        for (int i = 0; i < 3; i++) {
            difficulties[i] = "EASY";
            points[i] = 100;
            difficulties[i + 3] = "MEDIUM";
            points[i + 3] = 150;
            difficulties[i + 6] = "HARD";
            points[i + 6] = 200;
        }
        for (int i = 0; i < 9; i++) {
            UUID questionId = UUID.randomUUID();
            jdbcTemplate.update("""
                    INSERT INTO questions (id, round_id, question_scope, question_text, content_format,
                                           difficulty, points, status, created_at, updated_at)
                    VALUES (?::uuid, ?::uuid, 'MAIN', ?, 'PLAIN_TEXT', ?, ?, 'READY', now(), now())
                    """, questionId, roundId, "Question " + i + " " + UUID.randomUUID(), difficulties[i], points[i]);
            String[] labels = {"A", "B", "C", "D"};
            for (int optionIndex = 0; optionIndex < labels.length; optionIndex++) {
                jdbcTemplate.update("""
                        INSERT INTO question_options (id, question_id, option_label, option_text, content_format,
                                                      is_correct, created_at)
                        VALUES (?::uuid, ?::uuid, ?, ?, 'PLAIN_TEXT', ?, now())
                        """, UUID.randomUUID(), questionId, labels[optionIndex], "Option " + labels[optionIndex],
                        optionIndex == 0);
            }
        }
    }

    private String roundStatus(UUID roundId) {
        return jdbcTemplate.queryForObject("SELECT status FROM rounds WHERE id=?", String.class, roundId);
    }

    private Boolean globalPaused(UUID competitionId) {
        return jdbcTemplate.queryForObject("SELECT global_paused FROM competitions WHERE id=?", Boolean.class, competitionId);
    }

    private int count(String sql, Object... args) {
        Number c = jdbcTemplate.queryForObject(sql, Number.class, args);
        return c == null ? 0 : c.intValue();
    }

    private interface Task {
        void run() throws Exception;
    }

    private int runConcurrently(int threads, Task task) throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger successes = new AtomicInteger();
        ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();
        try {
            for (int i = 0; i < threads; i++) {
                executor.submit(() -> {
                    ready.countDown();
                    try {
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            return;
                        }
                        task.run();
                        successes.incrementAndGet();
                    } catch (Throwable ex) {
                        if (ex instanceof InterruptedException) {
                            Thread.currentThread().interrupt();
                        }
                        if (!isExpectedRejection(ex)) {
                            unexpected.add(ex);
                        }
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(unexpected).as("unexpected concurrent failures").isEmpty();
        return successes.get();
    }

    private static boolean isExpectedRejection(Throwable ex) {
        if (ex instanceof InvalidStateTransitionException || ex instanceof ConflictException) {
            return true;
        }
        Throwable cause = ex.getCause();
        while (cause != null) {
            if (cause instanceof InvalidStateTransitionException
                    || cause instanceof ConflictException
                    || cause instanceof org.springframework.dao.DataIntegrityViolationException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private void assertTestDatabaseOnly() {
        String url = environment.getProperty("spring.datasource.url", "");
        String flywayUrl = environment.getProperty("spring.flyway.url", "");
        String flywaySchemas = environment.getProperty("spring.flyway.schemas", "");
        String flywayDefaultSchema = environment.getProperty("spring.flyway.default-schema", "");

        assertThat(url)
                .as("test datasource must target only test-owned isolated schema")
                .isEqualTo(TEST_DATASOURCE_URL);
        assertThat(flywayUrl).isEqualTo(TEST_FLYWAY_URL);
        assertThat(flywaySchemas).isEqualTo(TEST_SCHEMA);
        assertThat(flywayDefaultSchema).isEqualTo(TEST_SCHEMA);
        assertThat(TEST_SCHEMA).startsWith(IsolatedTestSchema.SCHEMA_PREFIX);
        assertThat(flywaySchemas).isNotEqualTo("public");
        assertThat(IsolatedTestSchema.databaseNameOf(url)).isEqualTo("mathverse_test");
        assertThat(IsolatedTestSchema.databaseNameOf(flywayUrl)).isEqualTo("mathverse_test");
        assertThat(IsolatedTestSchema.databaseNameOf(url)).isNotEqualTo("mathverse");
        assertThat(url).contains("currentSchema=" + TEST_SCHEMA);
        assertThat(url).doesNotContain("currentSchema=public");
    }
}
