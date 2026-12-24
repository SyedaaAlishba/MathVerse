package com.mathverse.integration;

import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.ConflictException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.submission.SubmissionResult;
import com.mathverse.submission.SubmissionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * PostgreSQL integrity coverage for Phase 1 submissions. Uses random fixture
 * UUIDs; append-only accepted submissions/score events are intentionally never
 * deleted. No DB triggers or constraints are disabled or weakened.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class SubmissionIntegrityIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";

    @Autowired private SubmissionService submissionService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws SQLException {
        assertTestDatabaseOnly();
    }

    @Test
    void wrongRoundQuestionPairing_rejected() {
        Fixture first = insertFixture("wrong-pair-a");
        Fixture second = insertFixture("wrong-pair-b");

        assertThatThrownBy(() -> submit(first.teamId(), first.roundId(), second.questionId(), first.correctOptionId()))
                .isInstanceOf(InvalidStateTransitionException.class);
        assertNoSubmission(first.teamId(), first.questionId());
        assertNoSubmission(second.teamId(), second.questionId());
    }

    @Test
    void wrongCompetition_rejected() {
        Fixture first = insertFixture("wrong-comp-a");
        Fixture otherCompetition = insertFixture("wrong-comp-b");

        assertThatThrownBy(() -> submit(otherCompetition.teamId(), first.roundId(), first.questionId(), first.correctOptionId()))
                .isInstanceOf(ForbiddenOperationException.class);
        assertNoSubmission(otherCompetition.teamId(), first.questionId());
        assertNoSubmission(first.teamId(), first.questionId());
    }

    @Test
    void inactiveTeam_rejected() {
        Fixture f = insertFixture("inactive-team");
        jdbcTemplate.update("UPDATE teams SET status = 'INACTIVE', updated_at = now() WHERE id = ?::uuid", f.teamId());

        assertThatThrownBy(() -> submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId()))
                .isInstanceOf(ForbiddenOperationException.class);
        assertNoSubmission(f.teamId(), f.questionId());
    }

    @Test
    void ineligibleTeam_rejected() {
        Fixture f = insertFixture("ineligible-team");
        jdbcTemplate.update(
                "UPDATE round_participation SET eligibility_status = 'ELIMINATED', updated_at = now() WHERE round_id = ?::uuid AND team_id = ?::uuid",
                f.roundId(), f.teamId());

        assertThatThrownBy(() -> submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId()))
                .isInstanceOf(ForbiddenOperationException.class);
        assertNoSubmission(f.teamId(), f.questionId());
    }

    @Test
    void sameOptionRetry_returnsOriginalAcceptedSubmission_withoutDuplicateScoring() {
        Fixture f = insertFixture("same-option-retry");

        SubmissionResult first = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());
        SubmissionResult retry = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());

        assertThat(first.alreadyAccepted()).isFalse();
        assertThat(retry.alreadyAccepted()).isTrue();
        assertThat(retry.submissionId()).isEqualTo(first.submissionId());
        assertThat(retry.questionId()).isEqualTo(first.questionId());
        assertThat(retry.acceptedAt()).isEqualTo(first.acceptedAt());
        assertExactlyOneAcceptedAndScoreEvent(f.teamId(), f.questionId(), first.submissionId());
    }

    @Test
    void differentOptionRetry_returnsConflict_withoutDuplicateScoring() {
        Fixture f = insertFixture("different-option-retry");

        SubmissionResult first = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());

        ConflictException ex = catchConflict(() -> submit(f.teamId(), f.roundId(), f.questionId(), f.wrongOptionId()));

        assertThat(ex.status().value()).isEqualTo(409);
        assertExactlyOneAcceptedAndScoreEvent(f.teamId(), f.questionId(), first.submissionId());
    }

    @Test
    void retryAfterPause_returnsExistingAcceptedSubmission() {
        Fixture f = insertFixture("retry-pause");
        SubmissionResult first = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());

        jdbcTemplate.update("""
                UPDATE rounds
                   SET status = 'PAUSED', paused_at = now(), remaining_seconds_at_pause = 30, updated_at = now()
                 WHERE id = ?::uuid
                """, f.roundId());

        SubmissionResult retry = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());
        assertRetryMatchesOriginal(first, retry);
        assertExactlyOneAcceptedAndScoreEvent(f.teamId(), f.questionId(), first.submissionId());
    }

    @Test
    void retryAfterClosure_returnsExistingAcceptedSubmission() {
        Fixture f = insertFixture("retry-closure");
        SubmissionResult first = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());

        jdbcTemplate.update("""
                UPDATE rounds
                   SET status = 'ROUND_CLOSED', paused_at = NULL, remaining_seconds_at_pause = NULL,
                       closed_at = now(), updated_at = now()
                 WHERE id = ?::uuid
                """, f.roundId());

        SubmissionResult retry = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());
        assertRetryMatchesOriginal(first, retry);
        assertExactlyOneAcceptedAndScoreEvent(f.teamId(), f.questionId(), first.submissionId());
    }

    @Test
    void retryAfterDeadline_returnsExistingAcceptedSubmission() {
        Fixture f = insertFixture("retry-deadline");
        SubmissionResult first = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());

        jdbcTemplate.update(
                "UPDATE rounds SET deadline_at = now() - interval '1 minute', updated_at = now() WHERE id = ?::uuid",
                f.roundId());

        SubmissionResult retry = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());
        assertRetryMatchesOriginal(first, retry);
        assertExactlyOneAcceptedAndScoreEvent(f.teamId(), f.questionId(), first.submissionId());
    }

    @Test
    void retryAfterPauseClosureAndDeadline_withDifferentOption_returnsConflictBeforeStateChecks() {
        Fixture f = insertFixture("retry-different-closed");
        SubmissionResult first = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());

        jdbcTemplate.update("""
                UPDATE rounds
                   SET status = 'ROUND_CLOSED', paused_at = NULL, remaining_seconds_at_pause = NULL,
                       closed_at = now(), deadline_at = now() - interval '1 minute', updated_at = now()
                 WHERE id = ?::uuid
                """, f.roundId());

        ConflictException ex = catchConflict(() -> submit(f.teamId(), f.roundId(), f.questionId(), f.wrongOptionId()));

        assertThat(ex.status().value()).isEqualTo(409);
        assertExactlyOneAcceptedAndScoreEvent(f.teamId(), f.questionId(), first.submissionId());
    }

    @Test
    void newSubmission_whenPausedClosedOrDeadlinePassed_rejected() {
        Fixture paused = insertFixture("new-paused");
        jdbcTemplate.update("""
                UPDATE rounds SET status = 'PAUSED', paused_at = now(), remaining_seconds_at_pause = 30, updated_at = now()
                 WHERE id = ?::uuid
                """, paused.roundId());
        assertThatThrownBy(() -> submit(paused.teamId(), paused.roundId(), paused.questionId(), paused.correctOptionId()))
                .isInstanceOf(InvalidStateTransitionException.class);

        Fixture closed = insertFixture("new-closed");
        jdbcTemplate.update("""
                UPDATE rounds SET status = 'ROUND_CLOSED', closed_at = now(), updated_at = now()
                 WHERE id = ?::uuid
                """, closed.roundId());
        assertThatThrownBy(() -> submit(closed.teamId(), closed.roundId(), closed.questionId(), closed.correctOptionId()))
                .isInstanceOf(InvalidStateTransitionException.class);

        Fixture expired = insertFixture("new-expired");
        jdbcTemplate.update("UPDATE rounds SET deadline_at = now() - interval '1 second', updated_at = now() WHERE id = ?::uuid",
                expired.roundId());
        assertThatThrownBy(() -> submit(expired.teamId(), expired.roundId(), expired.questionId(), expired.correctOptionId()))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void nullSelectedOption_returns400ApiError() throws Exception {
        Fixture f = insertFixture("null-option");
        String path = submissionPath(f.roundId(), f.questionId());

        mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"selectedOptionId\":null}")
                        .with(teamAuthentication(f.teamId())).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.path").value(path))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.details").isArray());
        assertNoSubmission(f.teamId(), f.questionId());
    }

    @Test
    void malformedSelectedOption_returns400ApiError() throws Exception {
        Fixture f = insertFixture("malformed-option");
        String path = submissionPath(f.roundId(), f.questionId());

        mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"selectedOptionId\":\"not-a-uuid\"}")
                        .with(teamAuthentication(f.teamId())).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.path").value(path))
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.details").isArray());
        assertNoSubmission(f.teamId(), f.questionId());
    }

    @Test
    void concurrentDuplicateSubmissions_exactlyOneSubmissionAndOneScoreEvent() throws InterruptedException {
        Fixture f = insertFixture("concurrent-duplicate");

        int threads = 10;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < threads; i++) {
            executor.execute(() -> {
                try {
                    start.await();
                    submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());
                } catch (Throwable t) {
                    failures.add(t);
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();
        executor.shutdown();
        assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        assertThat(failures).isEmpty();

        long submissionId = count("SELECT COUNT(*) FROM submissions WHERE team_id = ?::uuid AND question_id = ?::uuid",
                f.teamId(), f.questionId());
        UUID submissionUuid = jdbcTemplate.queryForObject(
                "SELECT id FROM submissions WHERE team_id = ?::uuid AND question_id = ?::uuid",
                UUID.class, f.teamId(), f.questionId());
        assertThat(submissionId).isOne();
        assertExactlyOneAcceptedAndScoreEvent(f.teamId(), f.questionId(), submissionUuid);
    }

    // ---------------------------------------------------------------- helpers

    private record Fixture(UUID competitionId, UUID teamId, UUID roundId, UUID questionId,
                           UUID correctOptionId, UUID wrongOptionId) {
    }

    private SubmissionResult submit(UUID teamId, UUID roundId, UUID questionId, UUID selectedOptionId) {
        return submissionService.acceptSubmission(teamId, roundId, questionId, selectedOptionId);
    }

    private Fixture insertFixture(String marker) {
        String id = marker + "-" + UUID.randomUUID();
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
                VALUES (?::uuid, ?::uuid, 'MAIN', ?, 'PLAIN_TEXT', 'EASY', 100, 'PUBLISHED', ?::uuid, ?::uuid, now(), now())
                """, questionId, roundId, id + "-question", adminId, adminId);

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

    private void assertRetryMatchesOriginal(SubmissionResult original, SubmissionResult retry) {
        assertThat(retry.alreadyAccepted()).isTrue();
        assertThat(retry.submissionId()).isEqualTo(original.submissionId());
        assertThat(retry.questionId()).isEqualTo(original.questionId());
        assertThat(retry.acceptedAt()).isEqualTo(original.acceptedAt());
    }

    private void assertExactlyOneAcceptedAndScoreEvent(UUID teamId, UUID questionId, UUID submissionId) {
        assertThat(count("SELECT COUNT(*) FROM submissions WHERE team_id = ?::uuid AND question_id = ?::uuid",
                teamId, questionId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE submission_id = ?::uuid", submissionId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id = ?::uuid AND submission_id = ?::uuid",
                teamId, submissionId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id = ?::uuid", teamId)).isOne();
        assertThat(count("SELECT COUNT(*) FROM score_events WHERE team_id = ?::uuid AND round_id IN " +
                        "(SELECT round_id FROM submissions WHERE id = ?::uuid)", teamId, submissionId)).isOne();
    }

    private void assertNoSubmission(UUID teamId, UUID questionId) {
        assertThat(count("SELECT COUNT(*) FROM submissions WHERE team_id = ?::uuid AND question_id = ?::uuid",
                teamId, questionId)).isZero();
    }

    private ConflictException catchConflict(Runnable runnable) {
        try {
            runnable.run();
        } catch (ConflictException e) {
            return e;
        }
        throw new AssertionError("Expected ConflictException");
    }

    private long count(String sql, Object... params) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, params);
        return value == null ? 0 : value;
    }

    @Test
    void sameQuestionAssignedToMultipleRounds_sameOptionReturnsOriginalDifferentOptionConflicts_noRaw500() {
        Fixture f = insertFixture("multi-round-same-question");
        SubmissionResult first = submit(f.teamId(), f.roundId(), f.questionId(), f.correctOptionId());

        UUID round2Id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO rounds (
                    id, competition_id, round_number, round_name, status, duration_seconds, created_at, updated_at
                ) VALUES (?::uuid, ?::uuid, 2, 'Round 2', 'READY', 1200, now(), now())
                """, round2Id, f.competitionId());
        jdbcTemplate.update("""
                INSERT INTO round_questions (id, round_id, question_id, created_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, now())
                """, UUID.randomUUID(), round2Id, f.questionId());
        jdbcTemplate.update("""
                INSERT INTO round_participation (
                    id, round_id, team_id, eligibility_status, created_at, updated_at
                ) VALUES (?::uuid, ?::uuid, ?::uuid, 'ELIGIBLE', now(), now())
                """, UUID.randomUUID(), round2Id, f.teamId());

        SubmissionResult sameOptionRetry = submit(f.teamId(), round2Id, f.questionId(), f.correctOptionId());
        assertRetryMatchesOriginal(first, sameOptionRetry);

        ConflictException different = catchConflict(() -> submit(f.teamId(), round2Id, f.questionId(), f.wrongOptionId()));
        assertThat(different.status().value()).isEqualTo(409);
        assertThat(different.getMessage()).contains("different answer");

        assertExactlyOneAcceptedAndScoreEvent(f.teamId(), f.questionId(), first.submissionId());
    }

    private static String submissionPath(UUID roundId, UUID questionId) {
        return "/api/v1/team/rounds/" + roundId + "/questions/" + questionId + "/submissions";
    }

    private static RequestPostProcessor teamAuthentication(UUID teamId) {
        AuthPrincipal principal = new AuthPrincipal(teamId, "team1", "Team One", AuthPrincipal.Role.TEAM);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }

    private void assertTestDatabaseOnly() throws SQLException {
        try (var connection = jdbcTemplate.getDataSource().getConnection()) {
            String dataSourceUrl = connection.getMetaData().getURL();
            assertThat(dataSourceUrl)
                    .as("integration tests must run against mathverse_test only, never the dev database")
                    .isEqualTo(TEST_DATASOURCE_URL);
        }
    }
}
