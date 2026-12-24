package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import com.mathverse.submission.SubmissionResult;
import com.mathverse.superover.PauseCause;
import com.mathverse.superover.SuperOverCreationRequest;
import com.mathverse.superover.SuperOverService;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakQuestion;
import com.mathverse.superover.TieBreakQuestionRepository;
import com.mathverse.superover.TieBreakRepository;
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
 * Real-PostgreSQL concurrency verification for {@link SuperOverService}. Single atomic
 * transactions + {@code PESSIMISTIC_WRITE} row locks + transactional advisory locks +
 * append-only inserts + DB unique constraints ({@code uq_tie_breaks_competition},
 * {@code uq_tie_break_questions_tie_break_number}, {@code uq_submissions_team_question})
 * prevent duplicate execution, invalid transitions, and double counting under concurrency.
 *
 * <p>Gated on {@code TEST_DB_PASSWORD}; runs against a freshly migrated, test-owned
 * isolated schema; append-only records in test-owned data are never updated/deleted;
 * no triggers disabled; no constraints weakened; random UUIDs. The test-created schema
 * (only) is dropped on teardown; no pre-existing records are read, modified, or removed.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@org.junit.jupiter.api.Order(Integer.MAX_VALUE)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SuperOverServiceConcurrencyIntegrationTest {

    /** Unique test-owned empty schema; nothing pre-existing is read, modified, or removed. */
    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("super_over_service_concurrency");
    private static final String TEST_DATASOURCE_URL = IsolatedTestSchema.testJdbcUrl(TEST_SCHEMA);
    private static final String TEST_FLYWAY_URL = IsolatedTestSchema.adminJdbcUrl();
    private static final int THREADS = 8;

    @Autowired private SuperOverService superOverService;
    @Autowired private QuestionService questionService;
    @Autowired private TieBreakRepository tieBreakRepository;
    @Autowired private TieBreakQuestionRepository tieBreakQuestionRepository;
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

    // ---------------------------------------------------- concurrent creation

    @Test
    void concurrency_duplicateExecution_invalidTransitions_andExactlyOnceSubmission() throws InterruptedException {
        assertTestDatabaseOnly();
        Fixture f = fixture();

        // ---- concurrent Super Over creation: exactly one tie break ----
        int creationSuccesses = runConcurrently(THREADS, () -> {
            superOverService.createSuperOver(
                    new SuperOverCreationRequest(f.competitionId, f.teamIds, 120), f.admin);
        });
        assertThat(creationSuccesses).isEqualTo(1); // duplicate execution rejected
        UUID tieBreakId = jdbcTemplate.queryForObject(
                "SELECT id FROM tie_breaks WHERE competition_id=?", UUID.class, f.competitionId);
        assertThat(count("SELECT COUNT(*) FROM tie_breaks WHERE competition_id=?", f.competitionId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM tie_break_participants WHERE tie_break_id=?", tieBreakId)).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM tie_break_questions WHERE tie_break_id=?", tieBreakId))
                .isEqualTo(f.selectedQuestionIds.size());

        // ---- concurrent question start: all selected questions started exactly once ----
        int startSuccesses = runConcurrently(THREADS, () -> {
            superOverService.startQuestion(tieBreakId, f.admin);
        });
        assertThat(startSuccesses).isEqualTo(1); // duplicate execution / invalid transition rejected
        TieBreakQuestion slot1 = tieBreakQuestionRepository.findByTieBreakIdAndQuestionNumber(tieBreakId, (short) 1).orElseThrow();
        assertThat(slot1.getStartedAt()).isNotNull();
        assertThat(slot1.getClosedAt()).isNull();
        assertThat(count("SELECT COUNT(*) FROM tie_break_questions WHERE tie_break_id=? AND started_at IS NOT NULL", tieBreakId))
                .isEqualTo(f.selectedQuestionIds.size());

        // ---- concurrent retries, same team + question + selected option + key:
        //      exactly one append-only row; consistent accepted result; no double insert ----
        UUID slotId = slot1.getId();
        UUID questionId = slot1.getQuestion().getId();
        UUID correctOption = jdbcTemplate.queryForObject(
                "SELECT id FROM question_options WHERE question_id=? AND is_correct=true", UUID.class, questionId);
        UUID teamId = f.teamIds.get(0);
        String retryKey = "k";

        ExecutorService retryExecutor = Executors.newFixedThreadPool(THREADS);
        CountDownLatch retryReady = new CountDownLatch(THREADS);
        CountDownLatch retryStart = new CountDownLatch(1);
        CountDownLatch retryDone = new CountDownLatch(THREADS);
        ConcurrentLinkedQueue<SubmissionResult> retryResults = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Throwable> retryUnexpected = new ConcurrentLinkedQueue<>();
        try {
            for (int i = 0; i < THREADS; i++) {
                retryExecutor.submit(() -> {
                    retryReady.countDown();
                    try {
                        if (!retryStart.await(5, TimeUnit.SECONDS)) {
                            return;
                        }
                        retryResults.add(superOverService.acceptSuperOverAnswer(teamId, slotId, correctOption));
                    } catch (Throwable ex) {
                        if (ex instanceof InterruptedException) {
                            Thread.currentThread().interrupt();
                        }
                        retryUnexpected.add(ex);
                    } finally {
                        retryDone.countDown();
                    }
                });
            }
            assertThat(retryReady.await(5, TimeUnit.SECONDS)).isTrue();
            retryStart.countDown();
            assertThat(retryDone.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            retryStart.countDown();
            retryExecutor.shutdownNow();
            assertThat(retryExecutor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(retryUnexpected).as("unexpected concurrent retry failures").isEmpty();
        assertThat(retryResults).hasSize(THREADS); // duplicates return already-accepted; no double insert
        assertThat(retryResults.stream().map(SubmissionResult::submissionId).distinct()).hasSize(1); // one accepted submission id
        assertThat(retryResults.stream().map(SubmissionResult::questionId).distinct()).containsExactly(questionId);
        assertThat(retryResults.stream().map(SubmissionResult::acceptedAt).distinct()).hasSize(1); // original acceptedAt returned to retries
        assertThat(retryResults.stream().filter(r -> !r.alreadyAccepted())).hasSize(1); // exactly one fresh insert
        assertThat(retryResults.stream().filter(SubmissionResult::alreadyAccepted)).hasSize(THREADS - 1); // rest are retries
        assertThat(count("SELECT COUNT(*) FROM submissions WHERE tie_break_question_id=? AND team_id=?", slotId, teamId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM submissions WHERE tie_break_question_id=? AND team_id=? AND points_awarded=100", slotId, teamId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE submission_id IN (SELECT id FROM submissions WHERE tie_break_question_id=?)", slotId)).isZero();
        // main scoring untouched
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id=?", teamId)).isZero();

        // ---- concurrent retries, same team + question + key but DIFFERENT selected options:
        //      serialized; exactly one accepted answer; losers conflict; no double insert ----
        TieBreakQuestion slot2 = tieBreakQuestionRepository.findByTieBreakIdAndQuestionNumber(tieBreakId, (short) 2).orElseThrow();
        UUID slot2Id = slot2.getId();
        UUID slot2QuestionId = slot2.getQuestion().getId();
        UUID slot2OptionA = jdbcTemplate.queryForObject(
                "SELECT id FROM question_options WHERE question_id=? AND is_correct=true", UUID.class, slot2QuestionId);
        UUID slot2OptionB = jdbcTemplate.queryForObject(
                "SELECT id FROM question_options WHERE question_id=? AND is_correct=false LIMIT 1", UUID.class, slot2QuestionId);

        int mixedThreads = 2; // one concurrent retry per selected option; no same-option winners in this race
        ExecutorService mixedExecutor = Executors.newFixedThreadPool(mixedThreads);
        CountDownLatch mixedReady = new CountDownLatch(mixedThreads);
        CountDownLatch mixedStart = new CountDownLatch(1);
        CountDownLatch mixedDone = new CountDownLatch(mixedThreads);
        AtomicInteger mixedAccepted = new AtomicInteger();
        ConcurrentLinkedQueue<Throwable> mixedConflicts = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Throwable> mixedUnexpected = new ConcurrentLinkedQueue<>();
        try {
            for (int i = 0; i < mixedThreads; i++) {
                final UUID selectedOption = i == 0 ? slot2OptionA : slot2OptionB;
                mixedExecutor.submit(() -> {
                    mixedReady.countDown();
                    try {
                        if (!mixedStart.await(5, TimeUnit.SECONDS)) {
                            return;
                        }
                        superOverService.acceptSuperOverAnswer(teamId, slot2Id, selectedOption);
                        mixedAccepted.incrementAndGet();
                    } catch (Throwable ex) {
                        if (ex instanceof InterruptedException) {
                            Thread.currentThread().interrupt();
                        }
                        if (ex instanceof com.mathverse.common.ConflictException) {
                            mixedConflicts.add(ex);
                        } else {
                            mixedUnexpected.add(ex);
                        }
                    } finally {
                        mixedDone.countDown();
                    }
                });
            }
            assertThat(mixedReady.await(5, TimeUnit.SECONDS)).isTrue();
            mixedStart.countDown();
            assertThat(mixedDone.await(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            mixedStart.countDown();
            mixedExecutor.shutdownNow();
            assertThat(mixedExecutor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(mixedUnexpected).as("unexpected concurrent mixed-option retry failures").isEmpty();
        assertThat(mixedAccepted).hasValue(1); // exactly one selected option can win
        assertThat(mixedConflicts).hasSize(1); // other selected option conflicts; no double insert
        assertThat(count("SELECT COUNT(*) FROM submissions WHERE tie_break_question_id=? AND team_id=?", slot2Id, teamId)).isEqualTo(1);

        // ------------------------- concurrent independent pause/resume -------------------------
        int pauseSuccesses = runConcurrently(THREADS, () -> superOverService.pauseSuperOver(tieBreakId, f.admin));
        assertThat(pauseSuccesses).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM tie_breaks WHERE id=? AND status='PAUSED'", tieBreakId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM competitions WHERE id=? AND global_paused=false", f.competitionId)).isEqualTo(1);

        int resumeSuccesses = runConcurrently(THREADS, () -> superOverService.resumeSuperOver(tieBreakId, f.admin));
        assertThat(resumeSuccesses).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM tie_breaks WHERE id=? AND status='ACTIVE'", tieBreakId)).isEqualTo(1);
        List<Instant> sharedDeadlines = jdbcTemplate.query(
                "SELECT deadline_at FROM tie_break_questions WHERE tie_break_id=?",
                (rs, rowNum) -> rs.getTimestamp("deadline_at").toInstant(), tieBreakId);
        assertThat(sharedDeadlines).hasSize(f.selectedQuestionIds.size());
        assertThat(sharedDeadlines).containsOnly(sharedDeadlines.get(0));
        assertThat(count("SELECT COUNT(*) FROM competitions WHERE id=? AND global_paused=false", f.competitionId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='SUPER_OVER_PAUSED'", tieBreakId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='SUPER_OVER_RESUMED'", tieBreakId)).isEqualTo(1);

        // ---- concurrent legacy recovery: classification + automatic resume happen exactly once ----
        superOverService.pauseSuperOver(tieBreakId, f.admin);
        jdbcTemplate.update(
                "UPDATE tie_breaks SET pause_cause=NULL, paused_at=now() - interval '5 seconds', "
                        + "remaining_seconds_at_pause=60, deadline_at=now() + interval '60 seconds' WHERE id=?",
                tieBreakId);

        int recoverySuccesses = runConcurrently(THREADS, () ->
                superOverService.recoverLegacyPauseCause(tieBreakId, f.admin, PauseCause.GLOBAL));

        assertThat(recoverySuccesses).isEqualTo(1); // losers see an already-classified/ACTIVE Super Over
        assertThat(count("SELECT COUNT(*) FROM tie_breaks WHERE id=? AND status='ACTIVE' AND pause_cause='NONE'",
                tieBreakId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='SUPER_OVER_PAUSE_CAUSE_RECOVERED'",
                tieBreakId)).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='SUPER_OVER_RESUMED'",
                tieBreakId)).isEqualTo(2); // one normal resume above + one automatic recovery resume
        List<Instant> recoveryDeadlines = jdbcTemplate.query(
                "SELECT deadline_at FROM tie_break_questions WHERE tie_break_id=?",
                (rs, rowNum) -> rs.getTimestamp("deadline_at").toInstant(), tieBreakId);
        assertThat(recoveryDeadlines).hasSize(f.selectedQuestionIds.size());
        assertThat(recoveryDeadlines).containsOnly(recoveryDeadlines.get(0));
    }

    // =============================================================== helpers

    private record Fixture(UUID competitionId, UUID round4Id, List<UUID> teamIds, AdminUser admin, String tag,
                           List<UUID> selectedQuestionIds) {
    }

    private Fixture fixture() {
        String tag = "SOC-" + UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused) VALUES (?,?, 'ACTIVE', now(), now(), false)",
                competitionId, tag);
        // Provision a test-owned ACTIVE admin inside the test-owned isolated schema.
        UUID adminId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at) VALUES (?,?,?,?, 'ACTIVE', now(), now())",
                adminId, tag + "-admin-" + UUID.randomUUID(), "not-a-real-hash", "Super Over Concurrency Test Admin");
        AdminUser admin = adminUserRepository.findById(adminId).orElseThrow();

        UUID round4 = UUID.randomUUID();
        java.sql.Timestamp ts = java.sql.Timestamp.from(Instant.now());
        for (int n = 1; n <= 4; n++) {
            UUID roundId = n == 4 ? round4 : UUID.randomUUID();
            if (n < 4) {
                jdbcTemplate.update(
                        "INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status, created_at, updated_at, closed_at, results_verified_at, results_published_at) VALUES (?,?,?,?,900, 'RESULTS_PUBLISHED', now(), now(), ?, ?, ?)",
                        roundId, competitionId, n, tag + "-r" + n, ts, ts, ts);
            } else {
                jdbcTemplate.update(
                        "INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status, created_at, updated_at, closed_at, results_verified_at) VALUES (?,?,?,?,900, 'RESULTS_VERIFIED', now(), now(), ?, ?)",
                        roundId, competitionId, n, tag + "-r" + n, ts, ts);
            }
        }

        UUID teamA = insertTeam(tag, "a");
        UUID teamB = insertTeam(tag, "b");
        insertRoundParticipation(round4, teamA);
        insertRoundParticipation(round4, teamB);
        insertRoundScore(round4, teamA, 1000);
        insertRoundScore(round4, teamB, 1000);

        for (int i = 0; i < 5; i++) {
            Question q = questionService.createQuestion(new QuestionInput(
                    null, QuestionScope.SUPER_OVER, tag + "-so-" + i, ContentFormat.PLAIN_TEXT, null, null,
                    QuestionDifficulty.HARD, 0,
                    List.of(
                            new QuestionInput.QuestionOptionInput(OptionLabel.A, "1", ContentFormat.PLAIN_TEXT, null, null, true),
                            new QuestionInput.QuestionOptionInput(OptionLabel.B, "2", ContentFormat.PLAIN_TEXT, null, null, false),
                            new QuestionInput.QuestionOptionInput(OptionLabel.C, "3", ContentFormat.PLAIN_TEXT, null, null, false),
                            new QuestionInput.QuestionOptionInput(OptionLabel.D, "4", ContentFormat.PLAIN_TEXT, null, null, false)
                    )), admin);
            questionService.markReady(q.getId(), admin);
        }
        // The approved workflow publishes only the Admin-selected one-or-two prepared questions.
        List<UUID> selectedQuestionIds = questionService.publishSuperOverQuestions(
                jdbcTemplate.queryForList(
                        "SELECT id FROM questions WHERE question_scope='SUPER_OVER' AND status='READY' ORDER BY created_at ASC, id ASC",
                        UUID.class).subList(0, 2),
                admin).stream().map(Question::getId).toList();
        return new Fixture(competitionId, round4, List.of(teamA, teamB), admin, tag, selectedQuestionIds);
    }

    private UUID insertTeam(String tag, String name) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO teams (id, team_login_id, team_name, registration_reference, password_hash, status, created_at, updated_at) VALUES (?,?,?,?,?, 'ACTIVE', now(), now())",
                id, tag + "-" + name + "-" + UUID.randomUUID(), name, tag + "-reg-" + UUID.randomUUID(), "x");
        return id;
    }

    private void insertRoundParticipation(UUID roundId, UUID teamId) {
        jdbcTemplate.update("INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at) VALUES (?,?,?, 'ELIGIBLE', now(), now())",
                UUID.randomUUID(), roundId, teamId);
    }

    private void insertRoundScore(UUID roundId, UUID teamId, int totalPoints) {
        jdbcTemplate.update("INSERT INTO round_scores (id, round_id, team_id, total_points, correct_answers, submitted_answers, updated_at) VALUES (?,?,?,?,0,0, now())",
                UUID.randomUUID(), roundId, teamId, totalPoints);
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
                        // expected rejections: duplicate execution / invalid transition / already-accepted handled inside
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
        // concurrent duplicate-execution / invalid-transition rejections are acceptable;
        // only unexpected technical failures fail the test.
        if (ex instanceof com.mathverse.common.InvalidStateTransitionException) {
            return true;
        }
        if (ex instanceof com.mathverse.common.ConflictException) {
            return true;
        }
        if (ex instanceof IllegalStateException) {
            return true;
        }
        // DB uniqueness backstop under races
        if (ex instanceof org.springframework.dao.DataIntegrityViolationException) {
            return true;
        }
        // Spring wraps transaction failures; inspect cause chain
        Throwable cause = ex.getCause();
        while (cause != null) {
            if (cause instanceof org.springframework.dao.DataIntegrityViolationException
                    || cause instanceof org.postgresql.util.PSQLException
                    || cause instanceof com.mathverse.common.InvalidStateTransitionException
                    || cause instanceof IllegalStateException) {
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
