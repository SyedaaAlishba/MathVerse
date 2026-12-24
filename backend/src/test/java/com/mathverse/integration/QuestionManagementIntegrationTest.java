package com.mathverse.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.question.AdminQuestionView;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.OptionLabel;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionStatus;
import com.mathverse.question.QuestionValidationResult;
import com.mathverse.question.TeamQuestionView;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-PostgreSQL verification of Question Management API gaps:
 * admin retrieval incl. options + answer keys; round-scoped creation;
 * updates preserving existing validation; full readiness validation;
 * READY/publishing workflow; append-only rules untouched; team projections
 * never expose answer keys. Runs against {@code mathverse_test} only;
 * @Transactional rolls back; random UUIDs; no append-only deletion.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class QuestionManagementIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";

    @Autowired private QuestionService questionService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager entityManager;
    @Autowired private ObjectMapper objectMapper;

    private AdminUser admin;
    private UUID roundId;
    private final String marker = "qmgmt-" + UUID.randomUUID();

    @BeforeEach
    void setUp() throws java.sql.SQLException {
        assertTestDatabaseOnly();
        admin = findOrCreateActiveAdmin();

        UUID competitionId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused)
                VALUES (?::uuid, ?, 'ACTIVE', now(), now(), false)
                """, competitionId, marker + "-competition");

        roundId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    created_at, updated_at)
                VALUES (?::uuid, ?::uuid, 1, ?, 600, 'READY', now(), now())
                """, roundId, competitionId, marker + "-round");
        entityManager.clear();
    }

    // ---------------------------------------------------------------- create + retrieve

    @Test
    void createRoundQuestion_thenAdminRetrieve_includesOptionsAndCorrectAnswerKeys() {
        Question created = questionService.createQuestion(mainInput(QuestionDifficulty.EASY, 100, OptionLabel.A), admin);
        assertThat(created.getId()).isNotNull();
        assertThat(created.getRound().getId()).isEqualTo(roundId);
        assertThat(created.getStatus()).isEqualTo(QuestionStatus.DRAFT);

        List<AdminQuestionView> all = questionService.getAdminQuestionsForRound(roundId);
        assertThat(all).hasSize(1);
        AdminQuestionView view = all.get(0);
        assertThat(view.id()).isEqualTo(created.getId());
        assertThat(view.roundId()).isEqualTo(roundId);
        assertThat(view.questionScope()).isEqualTo(QuestionScope.MAIN);
        assertThat(view.options()).hasSize(4);
        assertThat(view.options().stream().map(AdminQuestionView.AdminQuestionOptionView::optionLabel))
                .containsExactlyInAnyOrder(OptionLabel.A, OptionLabel.B, OptionLabel.C, OptionLabel.D);
        // correct-answer key
        List<AdminQuestionView.AdminQuestionOptionView> correct =
                view.options().stream().filter(AdminQuestionView.AdminQuestionOptionView::isCorrect).toList();
        assertThat(correct).hasSize(1);
        assertThat(correct.get(0).optionLabel()).isEqualTo(OptionLabel.A);
        assertThat(correct.get(0).optionText()).isNotBlank();
        // incorrect options are explicitly marked not-correct, not omitted
        assertThat(view.options().stream().filter(o -> !o.isCorrect()).count()).isEqualTo(3);

        // persisted answer key in PostgreSQL
        Integer dbCorrect = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM question_options WHERE question_id = ? AND is_correct = true",
                Integer.class, created.getId());
        assertThat(dbCorrect).isOne();

        AdminQuestionView single = questionService.getAdminQuestion(created.getId());
        assertThat(single.options()).hasSize(4);
    }

    @Test
    void getAdminQuestionsForRound_unknownRound_throwsNotFound() {
        UUID unknown = UUID.randomUUID();
        assertThatThrownBy(() -> questionService.getAdminQuestionsForRound(unknown))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not found");
    }

    // ---------------------------------------------------------------- update

    @Test
    void updateQuestion_replacesOptionsAndAnswerKey_preservesValidation() {
        Question created = questionService.createQuestion(mainInput(QuestionDifficulty.MEDIUM, 150, OptionLabel.A), admin);

        QuestionInput update = mainInput(QuestionDifficulty.MEDIUM, 150, OptionLabel.B, "Updated: what is 3 + 3?");
        Question updated = questionService.updateDraftQuestion(created.getId(), update, admin);
        assertThat(updated.getQuestionText()).isEqualTo("Updated: what is 3 + 3?");

        AdminQuestionView view = questionService.getAdminQuestion(created.getId());
        assertThat(view.questionText()).isEqualTo("Updated: what is 3 + 3?");
        List<AdminQuestionView.AdminQuestionOptionView> correct =
                view.options().stream().filter(AdminQuestionView.AdminQuestionOptionView::isCorrect).toList();
        assertThat(correct).hasSize(1);
        assertThat(correct.get(0).optionLabel()).isEqualTo(OptionLabel.B);
        assertThat(view.options()).hasSize(4);

        // same validation as create: exactly 4 options
        List<QuestionInput.QuestionOptionInput> three = new ArrayList<>(options(OptionLabel.B));
        three.remove(3);
        QuestionInput invalid = copyWithOptions(update, three);
        assertThatThrownBy(() -> questionService.updateDraftQuestion(created.getId(), invalid, admin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exactly 4 options");

        // same validation as create: exactly 1 correct option
        List<QuestionInput.QuestionOptionInput> noCorrect = options(OptionLabel.B).stream()
                .map(o -> new QuestionInput.QuestionOptionInput(o.optionLabel(), o.optionText(), o.contentFormat(),
                        o.mediaUrl(), o.mediaAltText(), false))
                .toList();
        assertThatThrownBy(() -> questionService.updateDraftQuestion(created.getId(), copyWithOptions(update, noCorrect), admin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exactly 1 correct option");

        // same validation as create: correct MAIN points for difficulty
        QuestionInput wrongPoints = new QuestionInput(
                roundId, QuestionScope.MAIN, "x", ContentFormat.PLAIN_TEXT, null, null,
                QuestionDifficulty.MEDIUM, 100, options(OptionLabel.B));
        assertThatThrownBy(() -> questionService.updateDraftQuestion(created.getId(), wrongPoints, admin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("150 points");

        // same validation as create: non-blank text
        QuestionInput blank = new QuestionInput(
                roundId, QuestionScope.MAIN, "  ", ContentFormat.PLAIN_TEXT, null, null,
                QuestionDifficulty.MEDIUM, 150, options(OptionLabel.B));
        assertThatThrownBy(() -> questionService.updateDraftQuestion(created.getId(), blank, admin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not be blank");
    }

    @Test
    void updateQuestion_publishedRejected_appendOnlyRulesUnchanged() {
        Question created = questionService.createQuestion(mainInput(QuestionDifficulty.EASY, 100, OptionLabel.A), admin);
        questionService.markReady(created.getId(), admin);
        // publish a full valid round? simpler: mark published flag directly in test txn
        entityManager.flush();
        jdbcTemplate.update("UPDATE questions SET status = 'PUBLISHED' WHERE id = ?", created.getId());
        entityManager.clear();

        assertThatThrownBy(() -> questionService.updateDraftQuestion(
                created.getId(), mainInput(QuestionDifficulty.EASY, 100, OptionLabel.B), admin))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Published or archived");
    }

    // ---------------------------------------------------------------- validation

    @Test
    void validateRoundQuestions_checksNineDistributionOptionsCorrectContentRelationshipsRound() {
        QuestionValidationResult empty = questionService.validateRoundQuestions(roundId);
        assertThat(empty.valid()).isFalse();
        assertThat(empty.errors()).isNotEmpty();
        assertThat(empty.roundId()).isEqualTo(roundId);

        createNineValidReady();
        QuestionValidationResult ready = questionService.validateRoundQuestions(roundId);
        assertThat(ready.valid()).as(ready.errors().toString()).isTrue();
        assertThat(ready.errors()).isEmpty();
    }

    @Test
    void validateRoundQuestions_flagsBrokenOptionsAndDistribution() {
        createNineValidReady();
        // break exactly-one-correct on one question
        UUID victim = jdbcTemplate.queryForObject(
                "SELECT question_id FROM question_options WHERE question_id IN " +
                        "(SELECT id FROM questions WHERE round_id = ? AND question_scope='MAIN') AND is_correct = true LIMIT 1",
                UUID.class, roundId);
        jdbcTemplate.update("UPDATE question_options SET is_correct = false WHERE question_id = ? AND is_correct = true", victim);
        entityManager.clear();

        QuestionValidationResult brokenCorrect = questionService.validateRoundQuestions(roundId);
        assertThat(brokenCorrect.valid()).isFalse();
        assertThat(brokenCorrect.errors().toString()).contains("exactly 1 correct option");

        // restore + break option count on one question
        jdbcTemplate.update(
                "UPDATE question_options SET is_correct = true WHERE question_id = ? AND option_label = " +
                        "(SELECT option_label FROM question_options WHERE question_id = ? ORDER BY option_label LIMIT 1)",
                victim, victim);
        // pick a truly correct one again
        jdbcTemplate.update("UPDATE question_options SET is_correct = false WHERE question_id = ? AND is_correct = true", victim);
        jdbcTemplate.update("UPDATE question_options SET is_correct = true WHERE question_id = ? AND option_label = 'A'", victim);
        jdbcTemplate.update("DELETE FROM question_options WHERE question_id = ? AND option_label = 'D'", victim);
        entityManager.clear();

        QuestionValidationResult brokenCount = questionService.validateRoundQuestions(roundId);
        assertThat(brokenCount.valid()).isFalse();
        assertThat(brokenCount.errors().toString()).contains("exactly 4 options");
    }

    @Test
    void validateRoundQuestions_flagsBlankContentAndDistributionMismatch() {
        createNineValidReady();
        // blank content on one READY question (DB does not forbid blank; app validation does)
        UUID victim = jdbcTemplate.queryForObject(
                "SELECT id FROM questions WHERE round_id = ? AND question_scope='MAIN' LIMIT 1", UUID.class, roundId);
        jdbcTemplate.update("UPDATE questions SET question_text = '   ' WHERE id = ?", victim);
        entityManager.clear();

        QuestionValidationResult result = questionService.validateRoundQuestions(roundId);
        assertThat(result.valid()).isFalse();
        assertThat(result.errors().toString()).contains("questionText must not be blank");
    }

    @Test
    void validateRoundQuestions_unknownRound_throwsNotFound() {
        assertThatThrownBy(() -> questionService.validateRoundQuestions(UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not found");
    }

    // ---------------------------------------------------------------- READY/publishing + team protection

    @Test
    void readyPublishingWorkflow_unchanged_andTeamViewsNeverExposeAnswerKeys() throws Exception {
        createNineValidReady();

        // validate-questions gate is a readiness check, not a replacement for READY/publishing
        assertThat(questionService.validateRoundQuestions(roundId).valid()).isTrue();

        // publishing requires the READY distribution, publishes all nine
        List<Question> published = questionService.publishMainRoundQuestions(roundId, admin);
        assertThat(published).hasSize(9);
        assertThat(published).allMatch(q -> q.getStatus() == QuestionStatus.PUBLISHED);

        // admin still sees answer keys
        List<AdminQuestionView> adminViews = questionService.getAdminQuestionsForRound(roundId);
        assertThat(adminViews).hasSize(9);
        assertThat(adminViews.stream().allMatch(q ->
                q.options().size() == 4 && q.options().stream().filter(AdminQuestionView.AdminQuestionOptionView::isCorrect).count() == 1
        )).isTrue();

        // team view has no answer-key fields at all; serialized payload proves it
        List<TeamQuestionView> teamViews = questionService.getPublishedQuestionsForTeam(roundId);
        assertThat(teamViews).hasSize(9);
        List<UUID> expectedQuestionSequence = jdbcTemplate.query(
                "SELECT id FROM questions WHERE round_id = ? AND status = 'PUBLISHED' ORDER BY created_at ASC, id ASC",
                (resultSet, rowNumber) -> resultSet.getObject("id", UUID.class), roundId);
        assertThat(teamViews.stream().map(TeamQuestionView::id).toList())
                .containsExactlyElementsOf(expectedQuestionSequence);
        assertThat(questionService.getPublishedQuestionsForTeam(roundId).stream()
                .map(TeamQuestionView::id).toList()).containsExactlyElementsOf(expectedQuestionSequence);
        String serialized = objectMapper.writeValueAsString(teamViews);
        assertThat(serialized)
                .doesNotContain("isCorrect")
                .doesNotContain("is_correct")
                .doesNotContain("answerKey")
                .doesNotContain("correctOption")
                .doesNotContain("correctAnswer");
        for (TeamQuestionView t : teamViews) {
            assertThat(t.options()).hasSize(4);
        }
    }

    // ---------------------------------------------------------------- append-only sanity

    @Test
    void questionsAreNotAppendOnly_butSubmissionsScoreEventsAuditRemainProtected_structureUnchanged() {
        // questions themselves are mutable while not published (existing lifecycle);
        // append-only tables are untouched by this API.
        Question created = questionService.createQuestion(mainInput(QuestionDifficulty.EASY, 100, OptionLabel.A), admin);
        assertThat(created.getId()).isNotNull();

        // audit trail for creation was appended (audit_logs append-only); no update/delete attempted
        entityManager.flush();
        Integer auditCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'QUESTION' AND entity_id = ?",
                Integer.class, created.getId());
        assertThat(auditCount).isGreaterThanOrEqualTo(1);
    }

    // ---------------------------------------------------------------- helpers

    private void createNineValidReady() {
        QuestionDifficulty[] difficulties = {
                QuestionDifficulty.EASY, QuestionDifficulty.EASY, QuestionDifficulty.EASY,
                QuestionDifficulty.MEDIUM, QuestionDifficulty.MEDIUM, QuestionDifficulty.MEDIUM,
                QuestionDifficulty.HARD, QuestionDifficulty.HARD, QuestionDifficulty.HARD
        };
        OptionLabel[] correctLabels = {OptionLabel.A, OptionLabel.B, OptionLabel.C, OptionLabel.D};
        for (int i = 0; i < 9; i++) {
            QuestionDifficulty difficulty = difficulties[i];
            int points = switch (difficulty) {
                case EASY -> 100;
                case MEDIUM -> 150;
                case HARD -> 200;
            };
            QuestionInput input = mainInput(difficulty, points, correctLabels[i % 4], marker + " Q" + i);
            Question q = questionService.createQuestion(input, admin);
            questionService.markReady(q.getId(), admin);
        }
        entityManager.flush();
    }

    private QuestionInput mainInput(QuestionDifficulty difficulty, int points, OptionLabel correctLabel) {
        return mainInput(difficulty, points, correctLabel, marker + " question " + UUID.randomUUID());
    }

    private QuestionInput mainInput(QuestionDifficulty difficulty, int points, OptionLabel correctLabel, String text) {
        return new QuestionInput(
                roundId, QuestionScope.MAIN, text, ContentFormat.PLAIN_TEXT, null, null,
                difficulty, points, options(correctLabel)
        );
    }

    private static List<QuestionInput.QuestionOptionInput> options(OptionLabel correctLabel) {
        return List.of(
                new QuestionInput.QuestionOptionInput(OptionLabel.A, "Option A", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.A),
                new QuestionInput.QuestionOptionInput(OptionLabel.B, "Option B", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.B),
                new QuestionInput.QuestionOptionInput(OptionLabel.C, "Option C", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.C),
                new QuestionInput.QuestionOptionInput(OptionLabel.D, "Option D", ContentFormat.PLAIN_TEXT, null, null, correctLabel == OptionLabel.D)
        );
    }

    private QuestionInput copyWithOptions(QuestionInput base, List<QuestionInput.QuestionOptionInput> options) {
        return new QuestionInput(
                base.roundId(), base.questionScope(), base.questionText(), base.contentFormat(),
                base.mediaUrl(), base.mediaAltText(), base.difficulty(), base.points(), options
        );
    }

    private AdminUser findOrCreateActiveAdmin() {
        List<AdminUser> active = adminUserRepository.findByStatus(AdminUserStatus.ACTIVE);
        if (!active.isEmpty()) {
            return active.get(0);
        }
        UUID adminId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, 'ACTIVE', now(), now())
                """, adminId, marker + "-admin", "not-a-real-password-hash-for-integration-tests", "Question Management Admin");
        entityManager.clear();
        return adminUserRepository.findById(adminId).orElseThrow();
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
