package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.competition.CompetitionService;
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

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-PostgreSQL concurrency verification for competition creation (F-08:
 * competition creation race condition).
 *
 * <p>{@code createCompetition} is a check-then-insert on the "current"
 * competition: it reads the newest competition and only allows creation once
 * that predecessor is COMPLETED/ARCHIVED. It now takes the transactional
 * PostgreSQL advisory lock {@code pg_advisory_xact_lock(900006)} first and
 * re-reads the predecessor inside the same transaction, so concurrent requests
 * serialize instead of both observing an ended predecessor and both inserting
 * a current competition.
 *
 * <p>This test proves, against a real PostgreSQL server:
 * <ul>
 *   <li>duplicate concurrent creation requests succeed exactly once and every
 *       losing request is rejected by the unchanged ended-competition rule
 *       without leaving partial rows behind;</li>
 *   <li>creation is rejected while the current competition is NOT_STARTED or
 *       ACTIVE, no matter how many requests race;</li>
 *   <li>a creation request racing a completion of the current competition
 *       never yields two current (non-terminal) competitions.</li>
 * </ul>
 *
 * <p>Gated on {@code TEST_DB_PASSWORD}; runs against a freshly migrated,
 * test-owned isolated schema created by {@link IsolatedTestSchema} and dropped
 * on teardown. The schema starts empty, so every row it contains was created by
 * this class; no pre-existing schema, database, competition or other record is
 * read, modified, or removed, and no database is reset.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CompetitionCreationConcurrencyIntegrationTest {

    /** Unique test-owned empty schema; nothing pre-existing is read, modified, or removed. */
    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("comp_create_concurrency");
    private static final String TEST_DATASOURCE_URL = IsolatedTestSchema.testJdbcUrl(TEST_SCHEMA);
    private static final String TEST_FLYWAY_URL = IsolatedTestSchema.adminJdbcUrl();
    private static final int THREADS = 8;

    @Autowired private CompetitionService competitionService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private org.springframework.core.env.Environment environment;

    private final String marker = "f08-" + UUID.randomUUID();

    @DynamicPropertySource
    static void registerIsolatedSchema(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.register(registry, TEST_SCHEMA);
        // Full-width pool so all racing requests hold a connection at once and
        // genuinely contend on the creation gate (the shared test yml caps the
        // pool at 3). Scoped to this test class's Spring context only.
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> THREADS);
    }

    @AfterAll
    static void dropIsolatedSchema() {
        IsolatedTestSchema.dropSchema(TEST_SCHEMA);
    }

    // ------------------------------------------------- duplicate requests

    @Test
    void concurrentDuplicateCreationRequests_createExactlyOneCompetition() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdmin();
        resetCreationGateState();
        UUID predecessor = insertCompetition(marker + "-predecessor", "COMPLETED", Instant.now());
        UUID teamId = insertTeam();
        Map<Integer, List<UUID>> assignments = distribute(createQuestionPool36());
        List<UUID> teamIds = List.of(teamId);
        String name = marker + "-duplicate";

        int competitionsBefore = count("SELECT COUNT(*) FROM competitions");
        int roundsBefore = count("SELECT COUNT(*) FROM rounds");
        int membershipsBefore = count("SELECT COUNT(*) FROM competition_teams");
        int roundQuestionsBefore = count("SELECT COUNT(*) FROM round_questions");
        int participationBefore = count("SELECT COUNT(*) FROM round_participation");
        int scoresBefore = count("SELECT COUNT(*) FROM round_scores");
        int auditsBefore = count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_CREATED'");

        // Identical duplicate payloads: same name, same team, same 36 questions.
        RunResult result = runConcurrently(repeated(THREADS, "create",
                () -> competitionService.createCompetition(name, teamIds, assignments, admin)));

        assertThat(result.unexpected()).isEmpty();
        assertThat(result.successes().getOrDefault("create", 0))
                .as("exactly one duplicate request may create a competition")
                .isOne();
        assertThat(result.rejections())
                .hasSize(THREADS - 1)
                .allSatisfy(ex -> assertThat(ex)
                        .as("losing duplicate requests are rejected by the unchanged gate rule")
                        .isInstanceOf(InvalidStateTransitionException.class));

        // Exactly one competition row; every losing request left no rows behind.
        assertThat(count("SELECT COUNT(*) FROM competitions WHERE name=?", name)).isOne();
        assertThat(count("SELECT COUNT(*) FROM competitions")).isEqualTo(competitionsBefore + 1);
        assertThat(count("SELECT COUNT(*) FROM rounds")).isEqualTo(roundsBefore + 4);
        assertThat(count("SELECT COUNT(*) FROM competition_teams")).isEqualTo(membershipsBefore + 1);
        assertThat(count("SELECT COUNT(*) FROM round_questions")).isEqualTo(roundQuestionsBefore + 36);
        assertThat(count("SELECT COUNT(*) FROM round_participation")).isEqualTo(participationBefore + 1);
        assertThat(count("SELECT COUNT(*) FROM round_scores")).isEqualTo(scoresBefore + 1);

        UUID createdId = jdbcTemplate.queryForObject(
                "SELECT id FROM competitions WHERE name=?", UUID.class, name);
        assertThat(statusOf(createdId)).isEqualTo("NOT_STARTED");
        // The winner is the newest competition: later losers re-read it under the lock.
        assertThat(newestCompetitionId()).isEqualTo(createdId);

        // Approved creation rules are preserved for the single winner.
        List<Map<String, Object>> rounds = jdbcTemplate.queryForList(
                "SELECT round_number, duration_seconds, status FROM rounds WHERE competition_id=? "
                        + "ORDER BY round_number", createdId);
        assertThat(rounds).hasSize(4);
        assertThat(rounds).extracting(r -> ((Number) r.get("round_number")).intValue())
                .containsExactly(1, 2, 3, 4);
        assertThat(rounds).extracting(r -> ((Number) r.get("duration_seconds")).intValue())
                .containsExactly(900, 1500, 1500, 900);
        assertThat(rounds).extracting(r -> r.get("status")).containsOnly("READY");
        assertThat(count("SELECT COUNT(*) FROM competition_teams WHERE competition_id=? AND team_id=?",
                createdId, teamId)).isOne();
        assertThat(count("""
                SELECT COUNT(*) FROM round_questions rq
                JOIN rounds r ON r.id=rq.round_id WHERE r.competition_id=?
                """, createdId)).isEqualTo(36);
        assertThat(count("""
                SELECT COUNT(*) FROM round_participation rp
                JOIN rounds r ON r.id=rp.round_id WHERE r.competition_id=?
                """, createdId)).isOne();
        assertThat(count("""
                SELECT COUNT(*) FROM round_scores rs
                JOIN rounds r ON r.id=rs.round_id WHERE r.competition_id=?
                """, createdId)).isOne();

        // Exactly one creation audit; the previous competition stays intact.
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_CREATED' AND entity_id=?",
                createdId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_CREATED'"))
                .isEqualTo(auditsBefore + 1);
        assertThat(statusOf(predecessor)).isEqualTo("COMPLETED");
        assertThat(count("SELECT COUNT(*) FROM rounds WHERE competition_id=?", predecessor)).isZero();
    }

    // ------------------------------------- gate rejects while not ended

    @Test
    void concurrentCreationRejectedWhileCurrentCompetitionIsNotStarted() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdmin();
        resetCreationGateState();
        UUID current = insertCompetition(marker + "-current-not-started", "NOT_STARTED", Instant.now());
        assertThat(newestCompetitionId()).isEqualTo(current);

        int competitionsBefore = count("SELECT COUNT(*) FROM competitions");
        int roundsBefore = count("SELECT COUNT(*) FROM rounds");
        int auditsBefore = count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_CREATED'");

        RunResult result = runConcurrently(repeated(THREADS, "create",
                () -> competitionService.createCompetition(marker + "-blocked-not-started", null, null, admin)));

        assertThat(result.unexpected()).isEmpty();
        assertThat(result.successes()).isEmpty();
        assertThat(result.rejections())
                .hasSize(THREADS)
                .allSatisfy(ex -> assertThat(ex).isInstanceOf(InvalidStateTransitionException.class));
        assertThat(count("SELECT COUNT(*) FROM competitions")).isEqualTo(competitionsBefore);
        assertThat(count("SELECT COUNT(*) FROM rounds")).isEqualTo(roundsBefore);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_CREATED'"))
                .isEqualTo(auditsBefore);
        assertThat(statusOf(current)).isEqualTo("NOT_STARTED");
    }

    @Test
    void concurrentCreationRejectedWhileCurrentCompetitionIsActive() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdmin();
        resetCreationGateState();
        UUID current = insertCompetition(marker + "-current-active", "ACTIVE", Instant.now());
        assertThat(newestCompetitionId()).isEqualTo(current);

        int competitionsBefore = count("SELECT COUNT(*) FROM competitions");
        int roundsBefore = count("SELECT COUNT(*) FROM rounds");
        int auditsBefore = count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_CREATED'");

        RunResult result = runConcurrently(repeated(THREADS, "create",
                () -> competitionService.createCompetition(marker + "-blocked-active", null, null, admin)));

        assertThat(result.unexpected()).isEmpty();
        assertThat(result.successes()).isEmpty();
        assertThat(result.rejections())
                .hasSize(THREADS)
                .allSatisfy(ex -> assertThat(ex).isInstanceOf(InvalidStateTransitionException.class));
        assertThat(count("SELECT COUNT(*) FROM competitions")).isEqualTo(competitionsBefore);
        assertThat(count("SELECT COUNT(*) FROM rounds")).isEqualTo(roundsBefore);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_CREATED'"))
                .isEqualTo(auditsBefore);
        assertThat(statusOf(current)).isEqualTo("ACTIVE");
    }

    // ------------------------------------ creation racing a completion

    @Test
    void creationRacingCompletion_neverYieldsTwoCurrentCompetitions() throws InterruptedException {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdmin();
        resetCreationGateState();
        UUID activeCompetition = insertCompetition(marker + "-racing-active", "ACTIVE", Instant.now());
        insertPublishedRounds(activeCompetition);
        assertThat(newestCompetitionId()).isEqualTo(activeCompetition);
        String name = marker + "-racing-created";

        int competitionsBefore = count("SELECT COUNT(*) FROM competitions");
        int auditsBefore = count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_CREATED'");

        List<Task> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS - 1; i++) {
            tasks.add(new Task("create",
                    () -> competitionService.createCompetition(name, null, null, admin)));
        }
        tasks.add(new Task("end", () -> competitionService.endCompetition(activeCompetition, admin)));
        RunResult result = runConcurrently(tasks);

        int endSuccesses = result.successes().getOrDefault("end", 0);
        int createSuccesses = result.successes().getOrDefault("create", 0);
        int createAttempts = THREADS - 1;

        // The completion itself always succeeds (rounds are published, no Super Over).
        assertThat(endSuccesses).as("endCompetition must succeed").isOne();
        // Creation may only win after the predecessor ended, and at most once.
        assertThat(createSuccesses).isBetween(0, 1);
        assertThat(result.unexpected()).isEmpty();
        assertThat(result.rejections())
                .hasSize(createAttempts - createSuccesses)
                .allSatisfy(ex -> assertThat(ex).isInstanceOf(InvalidStateTransitionException.class));

        // The racing completion and any creation are mutually consistent:
        // never two current (non-terminal) competitions.
        assertThat(statusOf(activeCompetition)).isEqualTo("COMPLETED");
        assertThat(count("SELECT COUNT(*) FROM competitions WHERE status IN ('NOT_STARTED','ACTIVE')"))
                .isEqualTo(createSuccesses);
        assertThat(count("SELECT COUNT(*) FROM competitions")).isEqualTo(competitionsBefore + createSuccesses);
        assertThat(count("SELECT COUNT(*) FROM competitions WHERE name=?", name))
                .isEqualTo(createSuccesses);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE action='COMPETITION_CREATED'"))
                .isEqualTo(auditsBefore + createSuccesses);

        // Unrelated lifecycle data is untouched either way.
        assertThat(count("SELECT COUNT(*) FROM rounds WHERE competition_id=?", activeCompetition)).isEqualTo(4);
        assertThat(count("""
                SELECT COUNT(*) FROM rounds WHERE competition_id=? AND status='RESULTS_PUBLISHED'
                """, activeCompetition)).isEqualTo(4);

        if (createSuccesses == 1) {
            UUID createdId = jdbcTemplate.queryForObject(
                    "SELECT id FROM competitions WHERE name=?", UUID.class, name);
            assertThat(statusOf(createdId)).isEqualTo("NOT_STARTED");
            assertThat(newestCompetitionId()).isEqualTo(createdId);
            assertThat(count("SELECT COUNT(*) FROM rounds WHERE competition_id=?", createdId)).isEqualTo(4);
        }
    }

    // =============================================================== helpers

    private AdminUser activeAdmin() {
        UUID adminId = UUID.randomUUID();
        String tag = "F08-" + UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at) "
                        + "VALUES (?,?,?,?, 'ACTIVE', now(), now())",
                adminId, tag + "-admin", "not-a-real-hash", "Competition Creation Concurrency Admin");
        return adminUserRepository.findById(adminId).orElseThrow();
    }

    /**
     * Makes every competition already present in this test-owned schema
     * terminal, so each test seeds a well-defined newest ("current")
     * predecessor. The schema is created empty by this class and dropped on
     * teardown; only rows created by earlier methods of this class exist here,
     * so no pre-existing competition data is touched.
     */
    private void resetCreationGateState() {
        jdbcTemplate.update("UPDATE competitions SET status='ARCHIVED' WHERE status IN ('NOT_STARTED','ACTIVE')");
    }

    private UUID insertCompetition(String name, String status, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused)
                VALUES (?::uuid, ?, ?, ?, ?, false)
                """, id, name, status, Timestamp.from(createdAt), Timestamp.from(createdAt));
        return id;
    }

    /** Four fully published rounds so {@code endCompetition} prerequisites hold. */
    private void insertPublishedRounds(UUID competitionId) {
        int[] durations = {900, 1500, 1500, 900};
        for (int roundNumber = 1; roundNumber <= 4; roundNumber++) {
            jdbcTemplate.update("""
                    INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                        closed_at, results_verified_at, results_published_at, created_at, updated_at)
                    VALUES (?::uuid, ?::uuid, ?, ?, ?, 'RESULTS_PUBLISHED', now(), now(), now(), now(), now())
                    """, UUID.randomUUID(), competitionId, roundNumber,
                    "Round " + roundNumber, durations[roundNumber - 1]);
        }
    }

    private UUID insertTeam() {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO teams (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, '$2a$10$notarealhash', 'ACTIVE', now(), now())
                """, id, marker + "-team-" + UUID.randomUUID().toString().substring(0, 8),
                marker + " Team");
        return id;
    }

    /** 36 MAIN READY questions ordered per round as 3 EASY + 3 MEDIUM + 3 HARD. */
    private List<UUID> createQuestionPool36() {
        List<UUID> ids = new ArrayList<>(36);
        for (int round = 1; round <= 4; round++) {
            for (String difficulty : List.of("EASY", "MEDIUM", "HARD")) {
                for (int i = 0; i < 3; i++) {
                    ids.add(insertQuestion(difficulty));
                }
            }
        }
        return ids;
    }

    private UUID insertQuestion(String difficulty) {
        int points = switch (difficulty) {
            case "EASY" -> 100;
            case "MEDIUM" -> 150;
            default -> 200;
        };
        UUID questionId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO questions (id, round_id, question_scope, question_text, content_format,
                                       difficulty, points, status, created_at, updated_at)
                VALUES (?::uuid, NULL, 'MAIN', ?, 'PLAIN_TEXT', ?, ?, 'READY', now(), now())
                """, questionId, marker + " question " + UUID.randomUUID(), difficulty, points);
        for (String label : List.of("A", "B", "C", "D")) {
            jdbcTemplate.update("""
                    INSERT INTO question_options (id, question_id, option_label, option_text, content_format,
                                                  is_correct, created_at)
                    VALUES (?::uuid, ?::uuid, ?, ?, 'PLAIN_TEXT', ?, now())
                    """, UUID.randomUUID(), questionId, label, "Option " + label, "A".equals(label));
        }
        return questionId;
    }

    private static Map<Integer, List<UUID>> distribute(List<UUID> questions) {
        Map<Integer, List<UUID>> result = new LinkedHashMap<>();
        for (int round = 1; round <= 4; round++) {
            int from = (round - 1) * 9;
            result.put(round, List.copyOf(questions.subList(from, from + 9)));
        }
        return result;
    }

    private String statusOf(UUID competitionId) {
        return jdbcTemplate.queryForObject("SELECT status FROM competitions WHERE id=?", String.class, competitionId);
    }

    private UUID newestCompetitionId() {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM competitions ORDER BY created_at DESC LIMIT 1", UUID.class);
    }

    private int count(String sql, Object... args) {
        Number c = jdbcTemplate.queryForObject(sql, Number.class, args);
        return c == null ? 0 : c.intValue();
    }

    // ---------------------------------------------------- concurrency runner

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private record Task(String label, ThrowingRunnable action) {
    }

    private record RunResult(Map<String, Integer> successes,
                             List<Throwable> rejections,
                             List<Throwable> unexpected) {
    }

    private static List<Task> repeated(int times, String label, ThrowingRunnable action) {
        List<Task> tasks = new ArrayList<>(times);
        for (int i = 0; i < times; i++) {
            tasks.add(new Task(label, action));
        }
        return tasks;
    }

    /** Starts every task simultaneously and classifies outcomes per label. */
    private RunResult runConcurrently(List<Task> tasks) throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(tasks.size());
        Map<String, AtomicInteger> successes = new ConcurrentHashMap<>();
        List<Throwable> rejections = new java.util.concurrent.CopyOnWriteArrayList<>();
        ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();
        try {
            for (Task task : tasks) {
                executor.submit(() -> {
                    ready.countDown();
                    try {
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            return;
                        }
                        task.action().run();
                        successes.computeIfAbsent(task.label(), key -> new AtomicInteger())
                                .incrementAndGet();
                    } catch (Throwable ex) {
                        if (ex instanceof InterruptedException) {
                            Thread.currentThread().interrupt();
                        }
                        if ("create".equals(task.label()) && isExpectedCreationRejection(ex)) {
                            rejections.add(ex);
                        } else {
                            unexpected.add(ex);
                        }
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(done.await(60, TimeUnit.SECONDS)).isTrue();
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }
        Map<String, Integer> successSnapshot = new LinkedHashMap<>();
        successes.forEach((key, value) -> successSnapshot.put(key, value.get()));
        return new RunResult(successSnapshot, List.copyOf(rejections), List.copyOf(unexpected));
    }

    /** The only acceptable losing outcome for a creation request. */
    private static boolean isExpectedCreationRejection(Throwable ex) {
        if (ex instanceof InvalidStateTransitionException) {
            return true;
        }
        Throwable cause = ex.getCause();
        while (cause != null) {
            if (cause instanceof InvalidStateTransitionException) {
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
