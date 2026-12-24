package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.question.QuestionService;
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

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-PostgreSQL concurrency verification for F-11:
 * startRound vs archiveQuestion must serialize on advisory lock 900002 and
 * produce one consistent outcome (no partial state).
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class QuestionArchiveStartRoundConcurrencyIntegrationTest {

    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("q_archive_start_concurrency");
    private static final String TEST_DATASOURCE_URL = IsolatedTestSchema.testJdbcUrl(TEST_SCHEMA);
    private static final String TEST_FLYWAY_URL = IsolatedTestSchema.adminJdbcUrl();

    @Autowired private RoundService roundService;
    @Autowired private QuestionService questionService;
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

    @Test
    void startRoundAndArchiveQuestion_race_serializedWithConsistentOutcome() throws Exception {
        assertTestDatabaseOnly();
        AdminUser admin = activeAdmin();
        UUID competitionId = insertCompetition("q-archive-start");
        UUID roundId = insertRound(competitionId, 1, "READY");
        UUID questionToArchive = insertNineReadyMainQuestions(roundId);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        AtomicReference<Throwable> startError = new AtomicReference<>();
        AtomicReference<Throwable> archiveError = new AtomicReference<>();

        try {
            executor.submit(() -> {
                ready.countDown();
                try {
                    if (!start.await(5, TimeUnit.SECONDS)) return;
                    roundService.startRound(roundId, admin);
                } catch (Throwable t) {
                    startError.set(t);
                } finally {
                    done.countDown();
                }
            });
            executor.submit(() -> {
                ready.countDown();
                try {
                    if (!start.await(5, TimeUnit.SECONDS)) return;
                    questionService.archiveQuestion(questionToArchive, admin);
                } catch (Throwable t) {
                    archiveError.set(t);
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

        String roundStatus = jdbcTemplate.queryForObject("SELECT status FROM rounds WHERE id = ?", String.class, roundId);
        String questionStatus = jdbcTemplate.queryForObject("SELECT status FROM questions WHERE id = ?", String.class, questionToArchive);
        int archivedAudit = count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='QUESTION_ARCHIVED'", questionToArchive);
        int roundStartedAudit = count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='ROUND_STARTED'", roundId);

        boolean startWon = startError.get() == null && archiveError.get() instanceof InvalidStateTransitionException;
        boolean archiveWon = archiveError.get() == null && startError.get() instanceof InvalidStateTransitionException;

        assertThat(startWon || archiveWon)
                .as("Expected exactly one consistent outcome. startError=%s archiveError=%s roundStatus=%s questionStatus=%s",
                        startError.get(), archiveError.get(), roundStatus, questionStatus)
                .isTrue();
        assertThat(startWon && archiveWon).isFalse();

        if (startWon) {
            // startRound committed first: round is ACTIVE and the question was published by start;
            // archive must be rejected because the assigned round is now ACTIVE.
            assertThat(roundStatus).isEqualTo("ACTIVE");
            assertThat(questionStatus).isEqualTo("PUBLISHED");
            assertThat(roundStartedAudit).isEqualTo(1);
            assertThat(archivedAudit).isZero();
            assertThat(archiveError.get()).hasMessageContaining("Cannot archive question");
            assertThat(archiveError.get()).hasMessageContaining("ACTIVE");
            // no partial/duplicate start side effects
            assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='QUESTION_PUBLISHED'", roundId)).isOne();
        } else {
            // archiveQuestion committed first: question archived; startRound must fail because
            // the round no longer has 9 READY questions.
            assertThat(roundStatus).isEqualTo("READY");
            assertThat(questionStatus).isEqualTo("ARCHIVED");
            assertThat(archivedAudit).isEqualTo(1);
            assertThat(roundStartedAudit).isZero();
            assertThat(startError.get()).hasMessageContaining("9 READY");
            // no partial start side effects
            assertThat(count("SELECT COUNT(*) FROM rounds WHERE id=? AND started_at IS NOT NULL", roundId)).isZero();
            assertThat(count("SELECT COUNT(*) FROM audit_logs WHERE entity_id=? AND action='QUESTION_PUBLISHED'", roundId)).isZero();
        }

        // In both outcomes the assignment row remains (source of truth preserved).
        assertThat(count("SELECT COUNT(*) FROM round_questions WHERE round_id=? AND question_id=?", roundId, questionToArchive))
                .isOne();
    }

    private AdminUser activeAdmin() {
        UUID adminId = UUID.randomUUID();
        String tag = "QAS-" + UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at) "
                        + "VALUES (?,?,?,?, 'ACTIVE', now(), now())",
                adminId, tag + "-admin", "not-a-real-hash", "Q Archive Start Concurrency Admin");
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

    private UUID insertRound(UUID competitionId, int roundNumber, String status) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?, ?, 900, ?, now(), now())
                """, id, competitionId, roundNumber, "Round " + roundNumber, status);
        return id;
    }

    /**
     * Inserts 9 READY MAIN questions for round 1 (3 EASY, 3 MEDIUM, 3 HARD) and returns one question id.
     * The DB trigger syncs round_questions assignments from questions.round_id.
     */
    private UUID insertNineReadyMainQuestions(UUID roundId) {
        String[] difficulties = {"EASY", "EASY", "EASY", "MEDIUM", "MEDIUM", "MEDIUM", "HARD", "HARD", "HARD"};
        int[] points = {100, 100, 100, 150, 150, 150, 200, 200, 200};
        UUID first = null;
        for (int i = 0; i < 9; i++) {
            UUID questionId = UUID.randomUUID();
            if (first == null) {
                first = questionId;
            }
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
        return first;
    }

    private int count(String sql, Object... args) {
        Number c = jdbcTemplate.queryForObject(sql, Number.class, args);
        return c == null ? 0 : c.intValue();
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
