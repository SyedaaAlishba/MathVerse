package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionStatus;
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

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SuperOverQuestionConcurrencyIntegrationTest {

    /** Unique test-owned empty schema; nothing pre-existing is read, modified, or removed. */
    private static final String TEST_SCHEMA = IsolatedTestSchema.newSchemaName("super_over_question_concurrency");
    private static final String TEST_DATASOURCE_URL = IsolatedTestSchema.testJdbcUrl(TEST_SCHEMA);
    private static final String TEST_FLYWAY_URL = IsolatedTestSchema.adminJdbcUrl();
    private static final String TEST_MARKER_PREFIX = "SuperOverQuestionConcurrencyIntegrationTest::";
    private static final String MAX_FIVE_REJECTION_MESSAGE = "Super Over question bank cannot exceed 5 active questions";

    private static final int THREADS = 8;
    private static final int EXPECTED_SUCCESSES = 5;
    private static final int EXPECTED_REJECTIONS = 3;

    private static final long LATCH_TIMEOUT_SECONDS = 5;
    private static final long EXECUTOR_TERMINATION_TIMEOUT_SECONDS = 30;

    @Autowired
    private QuestionService questionService;

    @Autowired
    private QuestionRepository questionRepository;

    @Autowired
    private QuestionOptionRepository questionOptionRepository;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Environment environment;

    private AdminUser activeAdmin;
    private String testRunMarker;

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
        assertTestDatabaseOnly();
        this.testRunMarker = TEST_MARKER_PREFIX + UUID.randomUUID();
        assertNoPreExistingSuperOverQuestions();
        insertTestOwnedActiveAdmin();
        this.activeAdmin = requireExactlyOneActiveAdmin();
    }

    @AfterEach
    void tearDown() {
        assertTestDatabaseOnly();
        cleanupTestCreatedQuestions();
        assertThat(countAllSuperOverQuestions())
                .as("all test-created Super Over questions must be removed; unrelated rows are not deleted")
                .isZero();
    }

    @Test
    void concurrentSuperOverCreation_producesExactlyFiveSuccessesAndThreeMaximumFiveRejections() throws InterruptedException {
        assertThat(countNonArchivedSuperOverQuestions())
                .as("initial non-archived Super Over question count")
                .isZero();

        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);

        AtomicInteger completed = new AtomicInteger();
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger expectedRejections = new AtomicInteger();
        AtomicInteger unexpectedFailures = new AtomicInteger();
        ConcurrentLinkedQueue<UUID> createdQuestionIds = new ConcurrentLinkedQueue<>();

        boolean tasksCompleted = false;
        try {
            for (int i = 0; i < THREADS; i++) {
                final int idx = i;
                executor.submit(() -> {
                    ready.countDown();
                    try {
                        assertThat(start.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                                .as("worker start latch timeout")
                                .isTrue();

                        Question saved = questionService.createQuestion(
                                superOverInput(testRunMarker + "-" + idx),
                                activeAdmin
                        );

                        createdQuestionIds.add(saved.getId());
                        successes.incrementAndGet();
                    } catch (IllegalStateException ex) {
                        if (isExpectedMaximumFiveRejection(ex)) {
                            expectedRejections.incrementAndGet();
                        } else {
                            unexpectedFailures.incrementAndGet();
                        }
                    } catch (Throwable ex) {
                        if (ex instanceof InterruptedException) {
                            Thread.currentThread().interrupt();
                        }
                        unexpectedFailures.incrementAndGet();
                    } finally {
                        completed.incrementAndGet();
                        done.countDown();
                    }
                });
            }

            assertThat(ready.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    .as("all workers ready")
                    .isTrue();
            start.countDown();
            tasksCompleted = done.await(EXECUTOR_TERMINATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(EXECUTOR_TERMINATION_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    .as("executor termination")
                    .isTrue();
        }

        assertThat(tasksCompleted).as("all workers completed").isTrue();
        assertThat(completed.get()).as("completed request count").isEqualTo(THREADS);
        assertThat(successes.get()).as("successful Super Over creations").isEqualTo(EXPECTED_SUCCESSES);
        assertThat(expectedRejections.get()).as("expected maximum-five rejections").isEqualTo(EXPECTED_REJECTIONS);
        assertThat(unexpectedFailures.get()).as("unexpected failures").isEqualTo(0);
        assertThat(successes.get() + expectedRejections.get() + unexpectedFailures.get())
                .as("total completed request classification")
                .isEqualTo(THREADS);

        assertThat(createdQuestionIds).as("created question ids").hasSize(EXPECTED_SUCCESSES);
        assertCreatedQuestionsAndOptions(List.copyOf(createdQuestionIds));

        assertThat(countNonArchivedSuperOverQuestions())
                .as("final non-archived Super Over question count")
                .isEqualTo(EXPECTED_SUCCESSES);
    }

    private QuestionInput superOverInput(String questionText) {
        return new QuestionInput(
                null,
                QuestionScope.SUPER_OVER,
                questionText,
                ContentFormat.PLAIN_TEXT,
                null,
                null,
                QuestionDifficulty.HARD,
                0,
                List.of(
                        new QuestionInput.QuestionOptionInput(OptionLabel.A, "1", ContentFormat.PLAIN_TEXT, null, null, true),
                        new QuestionInput.QuestionOptionInput(OptionLabel.B, "2", ContentFormat.PLAIN_TEXT, null, null, false),
                        new QuestionInput.QuestionOptionInput(OptionLabel.C, "3", ContentFormat.PLAIN_TEXT, null, null, false),
                        new QuestionInput.QuestionOptionInput(OptionLabel.D, "4", ContentFormat.PLAIN_TEXT, null, null, false)
                )
        );
    }

    private void assertCreatedQuestionsAndOptions(List<UUID> createdQuestionIds) {
        List<Question> createdQuestions = questionRepository.findAllById(createdQuestionIds);

        assertThat(createdQuestions).hasSize(EXPECTED_SUCCESSES);
        assertThat(createdQuestions.stream().map(Question::getId).collect(Collectors.toSet()))
                .hasSize(EXPECTED_SUCCESSES);

        assertThat(createdQuestions).allSatisfy(question -> {
            assertThat(question.getQuestionScope()).isEqualTo(QuestionScope.SUPER_OVER);
            assertThat(question.getDifficulty()).isEqualTo(QuestionDifficulty.HARD);
            assertThat(question.getPoints()).isZero();
            assertThat(question.getRound()).isNull();
            assertThat(question.getStatus()).isEqualTo(QuestionStatus.DRAFT);
            assertThat(question.getContentFormat()).isEqualTo(ContentFormat.PLAIN_TEXT);
            assertThat(question.getQuestionText()).startsWith(testRunMarker);

            List<QuestionOption> options = questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(question.getId());
            assertThat(options).hasSize(4);

            Set<OptionLabel> labels = options.stream()
                    .map(QuestionOption::getOptionLabel)
                    .collect(Collectors.toCollection(() -> EnumSet.noneOf(OptionLabel.class)));
            assertThat(labels).containsExactlyInAnyOrder(OptionLabel.A, OptionLabel.B, OptionLabel.C, OptionLabel.D);

            long correctCount = options.stream()
                    .filter(option -> Boolean.TRUE.equals(option.getIsCorrect()))
                    .count();
            assertThat(correctCount).isEqualTo(1);
            assertThat(options).allSatisfy(option -> {
                assertThat(option.getQuestion()).isNotNull();
                assertThat(option.getQuestion().getId()).isEqualTo(question.getId());
                assertThat(option.getContentFormat()).isEqualTo(ContentFormat.PLAIN_TEXT);
                assertThat(option.getOptionText()).isNotBlank();
            });
        });
    }

    private boolean isExpectedMaximumFiveRejection(IllegalStateException ex) {
        return ex.getMessage() != null && ex.getMessage().contains(MAX_FIVE_REJECTION_MESSAGE);
    }

    /** Provision a scratch ACTIVE admin owned by this test inside the isolated test-owned schema. */
    private void insertTestOwnedActiveAdmin() {
        jdbcTemplate.update("""
                INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', now(), now())
                """,
                UUID.randomUUID(),
                "mv-so-test-" + UUID.randomUUID(),
                "not-a-real-hash",
                "Super Over Isolated Test Admin");
    }

    private AdminUser requireExactlyOneActiveAdmin() {
        List<AdminUser> admins = adminUserRepository.findAll();
        assertThat(admins)
                .as("exactly ONE test-owned Admin account is required in the isolated schema; total AdminUser count must be 1")
                .hasSize(1);

        AdminUser admin = admins.get(0);
        assertThat(admin.getStatus())
                .as("the single existing Admin must be ACTIVE")
                .isEqualTo(AdminUserStatus.ACTIVE);
        assertThat(admin.getId()).isNotNull();
        return admin;
    }

    private void assertNoPreExistingSuperOverQuestions() {
        assertThat(questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER))
                .as("no pre-existing Super Over questions in test-owned isolated schema; unrelated rows are not deleted")
                .isEmpty();
        assertThat(countNonArchivedSuperOverQuestions()).isZero();
    }

    private long countNonArchivedSuperOverQuestions() {
        return questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER).stream()
                .filter(question -> question.getStatus() != QuestionStatus.ARCHIVED)
                .count();
    }

    private long countAllSuperOverQuestions() {
        return questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER).size();
    }

    private void cleanupTestCreatedQuestions() {
        String markerPattern = TEST_MARKER_PREFIX + "%";

        jdbcTemplate.update("""
                DELETE FROM question_options
                WHERE question_id IN (
                    SELECT id
                    FROM questions
                    WHERE question_scope = 'SUPER_OVER'
                      AND question_text LIKE ? ESCAPE '\\'
                )
                """, markerPattern);

        jdbcTemplate.update("""
                DELETE FROM questions
                WHERE question_scope = 'SUPER_OVER'
                  AND question_text LIKE ? ESCAPE '\\'
                """, markerPattern);
    }

    private void assertTestDatabaseOnly() {
        String dataSourceUrl = environment.getProperty("spring.datasource.url", "");
        String flywayUrl = environment.getProperty("spring.flyway.url", "");
        String flywaySchemas = environment.getProperty("spring.flyway.schemas", "");
        String flywayDefaultSchema = environment.getProperty("spring.flyway.default-schema", "");

        assertThat(dataSourceUrl)
                .as("test datasource must target only test-owned isolated schema")
                .isEqualTo(TEST_DATASOURCE_URL);
        assertThat(flywayUrl)
                .as("test Flyway target must be only test-owned isolated schema server")
                .isEqualTo(TEST_FLYWAY_URL);
        assertThat(flywaySchemas)
                .as("Flyway schema must be test-owned isolated schema")
                .isEqualTo(TEST_SCHEMA);
        assertThat(flywayDefaultSchema)
                .as("Flyway default schema must be test-owned isolated schema")
                .isEqualTo(TEST_SCHEMA);
        assertThat(TEST_SCHEMA).startsWith(IsolatedTestSchema.SCHEMA_PREFIX);
        assertThat(flywaySchemas).isNotEqualTo("public");
        assertThat(IsolatedTestSchema.databaseNameOf(dataSourceUrl)).isEqualTo("mathverse_test");
        assertThat(IsolatedTestSchema.databaseNameOf(flywayUrl)).isEqualTo("mathverse_test");
        assertThat(IsolatedTestSchema.databaseNameOf(dataSourceUrl)).isNotEqualTo("mathverse");
        assertThat(dataSourceUrl).doesNotContain("currentSchema=public");
        assertThat(dataSourceUrl).contains("currentSchema=" + TEST_SCHEMA);

        assertThat(environment.getProperty("spring.flyway.enabled", Boolean.class, true)).isTrue();
        assertThat(environment.getProperty("spring.flyway.clean-disabled", Boolean.class, false)).isTrue();
        assertThat(environment.getProperty("spring.flyway.clean-on-validation-error", Boolean.class, false)).isFalse();
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto", "validate")).isEqualTo("validate");
        assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class, true)).isFalse();
    }
}
