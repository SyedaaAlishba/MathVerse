package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.ConflictException;
import com.mathverse.common.InvalidPreviewTokenException;
import com.mathverse.team.CsvValidationException;
import com.mathverse.team.TeamImportConfirmResponse;
import com.mathverse.team.TeamImportPreviewResponse;
import com.mathverse.team.TeamImportService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-PostgreSQL verification of CSV confirmation idempotency and concurrency.
 *
 * <p>These tests are gated on {@code TEST_DB_PASSWORD}, exactly like the other DB
 * integration tests. They use separate Spring service calls so each confirmation
 * runs in its own transaction. The database constraint remains the final arbiter;
 * the service translates only the known import unique constraints to 409.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class TeamImportConcurrencyIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";
    private static final String MARKER_PREFIX = "RemediationC7IntegrationTest::";
    private static final long LATCH_TIMEOUT_SECONDS = 5;
    private static final long EXECUTOR_TERMINATION_TIMEOUT_SECONDS = 30;

    @Autowired
    private TeamImportService teamImportService;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Environment environment;

    private AdminUser activeAdmin;
    private String marker;
    private String teamLoginId;
    private String teamRegistrationReference;
    private String member1Reference;
    private String member2Reference;

    @BeforeEach
    void setUp() {
        assertTestDatabaseOnly();
        ensureSeededAdmin();
        List<AdminUser> admins = adminUserRepository.findAll();
        assertThat(admins)
                .as("exactly one seeded Admin is required; these tests never create or modify Admins")
                .hasSize(1);
        assertThat(admins.get(0).getStatus()).isEqualTo(AdminUserStatus.ACTIVE);
        activeAdmin = admins.get(0);

        marker = MARKER_PREFIX + UUID.randomUUID();
        teamLoginId = marker + "-team";
        teamRegistrationReference = marker + "-team-reg";
        member1Reference = marker + "-member-1";
        member2Reference = marker + "-member-2";
    }

    @AfterEach
    void tearDown() {
        assertTestDatabaseOnly();
        cleanupTestRows();
        assertThat(countTeamsForMarker()).as("all test-created teams are cleaned up").isZero();
    }

    @Test
    void sequentialRepeatConfirmation_rejectsConsumedTokenAndKeepsOneTeamAndOneAudit() {
        byte[] content = csvContent();
        String token = previewAndGetToken(content);
        long completionsBefore = countImportCompletionAudits();

        TeamImportConfirmResponse first = teamImportService.confirmImport(token, content, activeAdmin);
        assertThat(first.imported()).isTrue();
        assertThat(first.importedCount()).isEqualTo(1);

        assertThatThrownBy(() -> teamImportService.confirmImport(token, content, activeAdmin))
                .isInstanceOf(InvalidPreviewTokenException.class)
                .satisfies(exception -> assertThat(((InvalidPreviewTokenException) exception).publicMessage())
                        .contains("Preview the file again"));

        assertThat(countTeamsForMarker()).isEqualTo(1);
        assertThat(countMembersForTestTeam()).isEqualTo(2);
        assertThat(countImportCompletionAudits()).isEqualTo(completionsBefore + 1);
    }

    @Test
    void concurrentConfirmation_allowsExactlyOneSuccessAndNoPartialDataOrDuplicateCompletionAudit()
            throws InterruptedException {
        byte[] content = csvContent();
        String token = previewAndGetToken(content);
        long completionsBefore = countImportCompletionAudits();

        int workers = 2;
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(workers);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger expectedFailures = new AtomicInteger();
        AtomicInteger unexpectedFailures = new AtomicInteger();
        ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();

        boolean completed = false;
        try {
            for (int i = 0; i < workers; i++) {
                executor.submit(() -> {
                    ready.countDown();
                    try {
                        assertThat(start.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                                .as("worker start latch timeout")
                                .isTrue();
                        teamImportService.confirmImport(token, content, activeAdmin);
                        successes.incrementAndGet();
                    } catch (ConflictException | CsvValidationException | InvalidPreviewTokenException expected) {
                        expectedFailures.incrementAndGet();
                    } catch (Throwable unexpectedFailure) {
                        if (unexpectedFailure instanceof InterruptedException) {
                            Thread.currentThread().interrupt();
                        }
                        unexpected.add(unexpectedFailure);
                        unexpectedFailures.incrementAndGet();
                    } finally {
                        done.countDown();
                    }
                });
            }

            assertThat(ready.await(LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    .as("all workers ready")
                    .isTrue();
            start.countDown();
            completed = done.await(EXECUTOR_TERMINATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(EXECUTOR_TERMINATION_TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    .as("executor termination")
                    .isTrue();
        }

        assertThat(completed).as("both confirmations completed").isTrue();
        assertThat(successes.get()).as("exactly one successful confirmation transaction").isEqualTo(1);
        assertThat(expectedFailures.get())
                .as("the losing confirmation is rejected (consumed token, 409 conflict, or duplicate-validation 400)")
                .isEqualTo(1);
        assertThat(unexpectedFailures.get()).as("no unexpected failures").isZero();
        assertThat(unexpected).isEmpty();

        assertThat(countTeamsForMarker()).as("exactly one team row").isEqualTo(1);
        assertThat(countMembersForTestTeam()).as("the losing transaction inserted no members").isEqualTo(2);
        assertThat(countImportCompletionAudits())
                .as("exactly one completion audit was committed")
                .isEqualTo(completionsBefore + 1);
    }

    private String previewAndGetToken(byte[] content) {
        TeamImportPreviewResponse preview = teamImportService.previewImport(content, activeAdmin);
        assertThat(preview.valid()).isTrue();
        assertThat(preview.rowCount()).isEqualTo(1);
        assertThat(preview.token()).isNotBlank();
        return preview.token();
    }

    private byte[] csvContent() {
        String row = teamLoginId + ",\"Integration, Team\"," + teamRegistrationReference + ",Pass123!,"
                + "Alice," + member1Reference + ",Bob," + member2Reference + ",,";
        String csv = "team_login_id,team_name,registration_reference,password,"
                + "member_1_name,member_1_registration_reference,member_2_name,member_2_registration_reference,"
                + "member_3_name,member_3_registration_reference\n"
                + row + "\n";
        return csv.getBytes(StandardCharsets.UTF_8);
    }

    private long countTeamsForMarker() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM teams WHERE team_login_id LIKE ?",
                Long.class,
                MARKER_PREFIX + "%");
        return count == null ? 0 : count;
    }

    private long countMembersForTestTeam() {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM team_members
                WHERE team_id IN (SELECT id FROM teams WHERE team_login_id = ?)
                """, Long.class, teamLoginId);
        return count == null ? 0 : count;
    }

    private long countImportCompletionAudits() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE action = 'TEAM_IMPORT_COMPLETED'",
                Long.class);
        return count == null ? 0 : count;
    }

    private void cleanupTestRows() {
        jdbcTemplate.update("""
                DELETE FROM team_members
                WHERE team_id IN (SELECT id FROM teams WHERE team_login_id LIKE ?)
                """, MARKER_PREFIX + "%");
        jdbcTemplate.update("DELETE FROM teams WHERE team_login_id LIKE ?", MARKER_PREFIX + "%");
    }

    private void assertTestDatabaseOnly() {
        String dataSourceUrl = environment.getProperty("spring.datasource.url", "");
        String flywayUrl = environment.getProperty("spring.flyway.url", "");

        assertThat(dataSourceUrl)
                .as("test datasource must target only mathverse_test")
                .isEqualTo(TEST_DATASOURCE_URL);
        assertThat(flywayUrl)
                .as("test Flyway target must be only mathverse_test")
                .isEqualTo(TEST_DATASOURCE_URL);
        assertThat(dataSourceUrl).isNotEqualTo("jdbc:postgresql://localhost:5432/mathverse");
        assertThat(flywayUrl).isNotEqualTo("jdbc:postgresql://localhost:5432/mathverse");
        assertThat(environment.getProperty("spring.flyway.clean-disabled", Boolean.class, false)).isTrue();
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto", "validate")).isEqualTo("validate");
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
