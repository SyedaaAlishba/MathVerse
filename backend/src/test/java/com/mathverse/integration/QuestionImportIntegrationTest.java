package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionImportConfirmResponse;
import com.mathverse.question.QuestionImportPreviewResponse;
import com.mathverse.question.QuestionImportService;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionStatus;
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

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-PostgreSQL verification of the competition-wide question import: one CSV
 * with all 36 questions and a {@code round} column (ROUND_1..ROUND_4), preview
 * grouped by round and difficulty, then confirm creates 36 DRAFT questions
 * auto-assigned to their rounds. Flyway-migrated schema; @Transactional rolls
 * back. Runs against {@code mathverse_test} only.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class QuestionImportIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String REQUIRED_HEADER =
            "round,question_text,option_a,option_b,option_c,option_d,correct_answer,difficulty,content_format";

    @Autowired private QuestionImportService questionImportService;
    @Autowired private QuestionService questionService;
    @Autowired private QuestionRepository questionRepository;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager entityManager;

    private AdminUser admin;
    private UUID competitionId;
    private final UUID round1 = UUID.randomUUID();
    private final UUID round2 = UUID.randomUUID();
    private final UUID round3 = UUID.randomUUID();
    private final UUID round4 = UUID.randomUUID();
    private final String marker = "qimport-" + UUID.randomUUID();

    @BeforeEach
    void setUp() throws SQLException {
        assertThat(jdbcTemplate.queryForObject("SELECT current_database()", String.class)).isEqualTo("mathverse_test");
        admin = findOrCreateActiveAdmin();

        competitionId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused)
                VALUES (?::uuid, ?, 'NOT_STARTED', now(), now(), false)
                """, competitionId, marker + "-competition");

        for (Map.Entry<UUID, Integer> entry : Map.of(
                round1, 1, round2, 2, round3, 3, round4, 4).entrySet()) {
            jdbcTemplate.update("""
                    INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                        created_at, updated_at)
                    VALUES (?::uuid, ?::uuid, ?, ?, 600, 'READY', now(), now())
                    """, entry.getKey(), competitionId, entry.getValue(), marker + "-round-" + entry.getValue());
        }
        entityManager.clear();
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
                """, adminId, marker + "-admin", "not-a-real-password-hash-for-integration-tests", "Question Import Admin");
        entityManager.clear();
        return adminUserRepository.findById(adminId).orElseThrow();
    }

    private static String csvField(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static String row(String roundLabel, String text, String difficulty, String contentType) {
        return String.join(",",
                csvField(roundLabel), csvField(text), csvField("1"), csvField("2"), csvField("3"), csvField("4"),
                csvField("A"), csvField(difficulty), csvField(contentType));
    }

    /** 36 valid rows: ROUND_1..ROUND_4, 9 each (3 EASY + 3 MEDIUM + 3 HARD). */
    private static byte[] valid36RowsCsv() {
        StringBuilder csv = new StringBuilder(REQUIRED_HEADER).append("\n");
        for (int r = 1; r <= 4; r++) {
            for (int i = 0; i < 3; i++) {
                csv.append(row("ROUND_" + r, "integration round " + r + " easy " + i, "EASY", "PLAIN_TEXT")).append("\n");
            }
            for (int i = 0; i < 3; i++) {
                csv.append(row("ROUND_" + r, "integration round " + r + " medium " + i, "MEDIUM", "MARKDOWN")).append("\n");
            }
            for (int i = 0; i < 3; i++) {
                csv.append(row("ROUND_" + r, "integration round " + r + " hard " + i, "HARD", "LATEX")).append("\n");
            }
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void previewValid36Rows_returnsValidPreviewGroupedByRoundAndDifficulty() {
        byte[] bytes = valid36RowsCsv();

        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, bytes, "questions.csv", admin);
        assertThat(preview.valid()).isTrue();
        assertThat(preview.errors()).isEmpty();
        assertThat(preview.rowCount()).isEqualTo(36);
        assertThat(preview.validRowCount()).isEqualTo(36);
        assertThat(preview.invalidRowCount()).isZero();
        assertThat(preview.token()).isNotNull();
        assertThat(preview.difficultyCounts()).containsEntry("EASY", 12).containsEntry("MEDIUM", 12).containsEntry("HARD", 12);

        assertThat(preview.roundGroups()).hasSize(4);
        for (int r = 1; r <= 4; r++) {
            var group = preview.roundGroups().get(r - 1);
            assertThat(group.roundNumber()).isEqualTo(r);
            assertThat(group.round()).isEqualTo("ROUND_" + r);
            assertThat(group.rowCount()).isEqualTo(9);
            assertThat(group.validRowCount()).isEqualTo(9);
            assertThat(group.easy()).isEqualTo(3);
            assertThat(group.medium()).isEqualTo(3);
            assertThat(group.hard()).isEqualTo(3);
        }
    }

    @Test
    void confirmImport_creates36DraftQuestionsAssignedToTheirRounds_withoutTouchingRoundOrCompetition() {
        byte[] bytes = valid36RowsCsv();

        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, bytes, "questions.csv", admin);
        assertThat(preview.valid()).isTrue();

        String token = preview.token();
        QuestionImportConfirmResponse result = questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", token, admin);
        entityManager.flush();
        entityManager.clear();

        assertThat(result.imported()).isTrue();
        assertThat(result.importedCount()).isEqualTo(36);
        assertThat(result.totalRowCount()).isEqualTo(36);
        assertThat(result.createdQuestionIds()).hasSize(36);
        assertThat(result.importedByRound()).containsEntry(1, 9).containsEntry(2, 9).containsEntry(3, 9).containsEntry(4, 9);

        for (int r = 1; r <= 4; r++) {
            UUID roundId = switch (r) {
                case 1 -> round1;
                case 2 -> round2;
                case 3 -> round3;
                case 4 -> round4;
                default -> throw new IllegalStateException();
            };
            List<Question> questions = new ArrayList<>(questionRepository.findByRoundId(roundId));
            assertThat(questions).as("round " + r).hasSize(9);
            assertThat(questions).allSatisfy(q -> assertThat(q.getStatus()).isEqualTo(QuestionStatus.DRAFT));
            assertThat(questions).allSatisfy(q -> assertThat(q.getQuestionScope().name()).isEqualTo("MAIN"));

            long easy = questions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.EASY).count();
            long medium = questions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.MEDIUM).count();
            long hard = questions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.HARD).count();
            assertThat(easy).as("round " + r + " easy").isEqualTo(3);
            assertThat(medium).as("round " + r + " medium").isEqualTo(3);
            assertThat(hard).as("round " + r + " hard").isEqualTo(3);

            for (Question q : questions) {
                int expected = switch (q.getDifficulty()) {
                    case EASY -> 100;
                    case MEDIUM -> 150;
                    case HARD -> 200;
                };
                assertThat(q.getPoints()).isEqualTo(expected);
            }

            // round_questions assignment exists for every imported question
            for (Question q : questions) {
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM round_questions WHERE round_id = ?::uuid AND question_id = ?::uuid",
                        Integer.class, roundId, q.getId())).isOne();
            }
        }

        // No round / competition state changed
        for (int r = 1; r <= 4; r++) {
            UUID roundId = switch (r) {
                case 1 -> round1;
                case 2 -> round2;
                case 3 -> round3;
                case 4 -> round4;
                default -> throw new IllegalStateException();
            };
            String roundStatus = jdbcTemplate.queryForObject("SELECT status FROM rounds WHERE id = ?", String.class, roundId);
            assertThat(roundStatus).as("round " + r).isEqualTo("READY");
        }
        String competitionStatus = jdbcTemplate.queryForObject("SELECT status FROM competitions WHERE id = ?", String.class, competitionId);
        assertThat(competitionStatus).isEqualTo("NOT_STARTED");
        Boolean globalPaused = jdbcTemplate.queryForObject("SELECT global_paused FROM competitions WHERE id = ?", Boolean.class, competitionId);
        assertThat(globalPaused).isFalse();

        // Admin can manually verify + mark READY (one of the imported questions)
        List<Question> round1Questions = new ArrayList<>(questionRepository.findByRoundId(round1));
        assertThat(round1Questions).isNotEmpty();
        Question marked = questionService.markReady(round1Questions.get(0).getId(), admin);
        assertThat(marked.getStatus()).isEqualTo(QuestionStatus.READY);
    }

    @Test
    void previewRejectsWrongDistributionWithClearErrorsAndImportsNothing() {
        // 36 rows but ROUND_1 has 9 EASY instead of 3-3-3; other rounds empty
        StringBuilder csv = new StringBuilder(REQUIRED_HEADER).append("\n");
        for (int i = 0; i < 9; i++) {
            csv.append(row("ROUND_1", marker + " easy " + i, "EASY", "PLAIN_TEXT")).append("\n");
        }
        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, csv.toString().getBytes(StandardCharsets.UTF_8), "questions.csv", admin);
        assertThat(preview.valid()).isFalse();
        assertThat(preview.token()).isNull();
        assertThat(preview.errors()).anyMatch(e -> e.rowNumber() == null
                && e.message().contains("Round ROUND_1: expected 9 valid questions (3 EASY + 3 MEDIUM + 3 HARD), found 9 (9 EASY + 0 MEDIUM + 0 HARD)"));

        // No questions inserted into this competition's rounds
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM questions WHERE round_id IN (?,?,?,?)",
                Long.class, round1, round2, round3, round4);
        assertThat(count).isZero();
    }

    @Test
    void confirmWithoutValidTokenImportsNothing() {
        byte[] bytes = valid36RowsCsv();
        assertThatThrownBy(() -> questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", "bogus-token", admin))
                .isInstanceOf(com.mathverse.common.InvalidPreviewTokenException.class);
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM questions WHERE round_id IN (?,?,?,?)",
                Long.class, round1, round2, round3, round4);
        assertThat(count).isZero();
    }

    private long questionsInMyRounds() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM questions WHERE round_id IN (?,?,?,?)",
                Long.class, round1, round2, round3, round4);
    }
}
