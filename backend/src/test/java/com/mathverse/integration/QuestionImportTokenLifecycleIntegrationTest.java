package com.mathverse.integration;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.common.InvalidPreviewTokenException;
import com.mathverse.question.QuestionImportConfirmResponse;
import com.mathverse.question.QuestionImportPreviewResponse;
import com.mathverse.question.QuestionImportService;
import com.mathverse.team.CsvPreviewToken;
import com.mathverse.team.CsvPreviewTokenRepository;
import com.mathverse.team.CsvPreviewTokenService;
import com.mathverse.team.PreviewTokenScope;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real-PostgreSQL verification of the persisted question-import preview-token
 * lifecycle: successful confirmation, expiry, stale/new-preview supersession,
 * changed-file rejection, repeated confirmation, and admin/competition binding.
 * Runs against {@code mathverse_test} only and rolls back its test rows.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class QuestionImportTokenLifecycleIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String REQUIRED_HEADER =
            "round,question_text,option_a,option_b,option_c,option_d,correct_answer,difficulty,content_format";

    @Autowired private QuestionImportService questionImportService;
    @Autowired private AdminUserRepository adminUserRepository;
    @Autowired private CsvPreviewTokenRepository previewTokenRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager entityManager;

    @Value("${app.csv.preview-signing-secret}")
    private String previewSigningSecret;

    private AdminUser adminA;
    private AdminUser adminB;
    private UUID competitionId;
    private UUID otherCompetitionId;
    private final List<UUID> roundIds = List.of(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private String marker;

    @BeforeEach
    void setUp() {
        assertThat(jdbcTemplate.queryForObject("SELECT current_database()", String.class)).isEqualTo("mathverse_test");
        marker = "qtoken-" + UUID.randomUUID();

        UUID adminAId = UUID.randomUUID();
        UUID adminBId = UUID.randomUUID();
        insertAdmin(adminAId, marker + "-admin-a", "Token Admin A");
        insertAdmin(adminBId, marker + "-admin-b", "Token Admin B");
        competitionId = insertCompetitionWithRounds(marker + "-competition", roundIds);
        otherCompetitionId = insertCompetitionWithRounds(marker + "-other-competition", List.of(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));

        entityManager.clear();
        adminA = adminUserRepository.findById(adminAId).orElseThrow();
        adminB = adminUserRepository.findById(adminBId).orElseThrow();
    }

    @Test
    void validPreviewToken_confirmsSuccessfully_andIsPersistedAsConsumedForAdminAndCompetition() {
        byte[] bytes = valid36RowsCsv("success");

        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, bytes, "questions.csv", adminA);
        assertThat(preview.valid()).isTrue();
        assertThat(preview.token()).isNotBlank();

        String tokenHash = QuestionImportService.sha256Hex(preview.token().getBytes(StandardCharsets.UTF_8));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT scope FROM csv_preview_tokens WHERE token_hash = ?", String.class, tokenHash))
                .isEqualTo("QUESTION_IMPORT");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT admin_id::text FROM csv_preview_tokens WHERE token_hash = ?", String.class, tokenHash))
                .isEqualTo(adminA.getId().toString());
        assertThat(jdbcTemplate.queryForObject(
                "SELECT competition_id::text FROM csv_preview_tokens WHERE token_hash = ?", String.class, tokenHash))
                .isEqualTo(competitionId.toString());

        QuestionImportConfirmResponse result = questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", preview.token(), adminA);
        assertThat(result.imported()).isTrue();
        assertThat(result.importedCount()).isEqualTo(36);
        assertThat(result.importedByRound())
                .containsEntry(1, 9).containsEntry(2, 9).containsEntry(3, 9).containsEntry(4, 9);
        assertThat(countQuestionsInRounds(roundIds)).isEqualTo(36);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT consumed_at IS NOT NULL FROM csv_preview_tokens WHERE token_hash = ?",
                Boolean.class, tokenHash)).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT invalidated_at IS NOT NULL FROM csv_preview_tokens WHERE token_hash = ?",
                Boolean.class, tokenHash)).isFalse();
    }

    @Test
    void expiredToken_isRejectedWithClearRePreviewMessage_andImportsNothing() {
        byte[] bytes = valid36RowsCsv("expired");
        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, bytes, "questions.csv", adminA);
        assertThat(preview.valid()).isTrue();

        // Build a persisted token issued 30 minutes ago (15 minute TTL -> already expired).
        String bindingHash = decodeBindingHash(preview.token());
        CsvPreviewTokenService expiredIssuer = new CsvPreviewTokenService(
                previewSigningSecret,
                Clock.offset(Clock.systemUTC(), Duration.ofMinutes(-30)),
                previewTokenRepository);
        CsvPreviewToken expired = expiredIssuer.issuePreviewToken(
                PreviewTokenScope.QUESTION_IMPORT, competitionId, adminA.getId(), bindingHash);

        assertThatThrownBy(() -> questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", expired.token(), adminA))
                .isInstanceOfSatisfying(InvalidPreviewTokenException.class, exception -> {
                    assertThat(exception.code()).isEqualTo("INVALID_PREVIEW_TOKEN");
                    assertThat(exception.getMessage()).containsIgnoringCase("expired");
                    assertThat(exception.publicMessage())
                            .contains("Preview the file again")
                            .doesNotContain("silently");
                });

        assertThat(countQuestionsInRounds(roundIds)).isZero();
    }

    @Test
    void newPreviewInvalidatesPreviousToken_evenForSameFile() {
        byte[] bytes = valid36RowsCsv("new-preview");
        QuestionImportPreviewResponse first = questionImportService.previewCompetitionImport(
                competitionId, bytes, "questions.csv", adminA);
        QuestionImportPreviewResponse second = questionImportService.previewCompetitionImport(
                competitionId, bytes, "questions.csv", adminA);

        assertThat(second.valid()).isTrue();
        assertThat(second.token()).isNotBlank().isNotEqualTo(first.token());

        assertThatThrownBy(() -> questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", first.token(), adminA))
                .isInstanceOfSatisfying(InvalidPreviewTokenException.class, exception ->
                        assertThat(exception.publicMessage()).contains("Preview the file again"));
        assertThat(countQuestionsInRounds(roundIds)).isZero();

        QuestionImportConfirmResponse confirmed = questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", second.token(), adminA);
        assertThat(confirmed.importedCount()).isEqualTo(36);
    }

    @Test
    void invalidNewPreviewAttemptStillInvalidatesPreviousValidToken() {
        byte[] validBytes = valid36RowsCsv("invalid-new-preview");
        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, validBytes, "questions.csv", adminA);
        assertThat(preview.valid()).isTrue();

        byte[] invalidBytes = (REQUIRED_HEADER + "\n").getBytes(StandardCharsets.UTF_8);
        QuestionImportPreviewResponse invalidPreview = questionImportService.previewCompetitionImport(
                competitionId, invalidBytes, "questions.csv", adminA);
        assertThat(invalidPreview.valid()).isFalse();
        assertThat(invalidPreview.token()).isNull();

        assertThatThrownBy(() -> questionImportService.confirmCompetitionImport(
                competitionId, validBytes, "questions.csv", preview.token(), adminA))
                .isInstanceOf(InvalidPreviewTokenException.class);
        assertThat(countQuestionsInRounds(roundIds)).isZero();
    }

    @Test
    void changedFileWithOldTokenIsRejected_andImportsNothing() {
        byte[] original = valid36RowsCsv("changed-file-original");
        byte[] changed = valid36RowsCsv("changed-file-new");
        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, original, "questions.csv", adminA);

        assertThatThrownBy(() -> questionImportService.confirmCompetitionImport(
                competitionId, changed, "questions.csv", preview.token(), adminA))
                .isInstanceOfSatisfying(InvalidPreviewTokenException.class, exception -> {
                    assertThat(exception.getMessage()).contains("does not match uploaded file");
                    assertThat(exception.publicMessage()).contains("Preview the file again");
                });
        assertThat(countQuestionsInRounds(roundIds)).isZero();
    }

    @Test
    void repeatedConfirmationWithConsumedTokenIsRejected_andDoesNotDuplicateQuestions() {
        byte[] bytes = valid36RowsCsv("repeat-confirm");
        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, bytes, "questions.csv", adminA);

        QuestionImportConfirmResponse first = questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", preview.token(), adminA);
        assertThat(first.importedCount()).isEqualTo(36);

        assertThatThrownBy(() -> questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", preview.token(), adminA))
                .isInstanceOfSatisfying(InvalidPreviewTokenException.class, exception -> {
                    assertThat(exception.getMessage()).containsIgnoringCase("already been used");
                    assertThat(exception.publicMessage()).contains("Preview the file again");
                });

        entityManager.flush();
        entityManager.clear();
        assertThat(countQuestionsInRounds(roundIds)).isEqualTo(36);
    }

    @Test
    void tokenIsBoundToActingAdmin_sessionConsistency() {
        byte[] bytes = valid36RowsCsv("wrong-admin");
        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, bytes, "questions.csv", adminA);

        assertThatThrownBy(() -> questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", preview.token(), adminB))
                .isInstanceOfSatisfying(InvalidPreviewTokenException.class, exception ->
                        assertThat(exception.publicMessage()).contains("Preview the file again"));
        assertThat(countQuestionsInRounds(roundIds)).isZero();

        QuestionImportConfirmResponse confirmed = questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", preview.token(), adminA);
        assertThat(confirmed.importedCount()).isEqualTo(36);
    }

    @Test
    void tokenIsBoundToCompetition_andCannotBeConfirmedAgainstAnotherCompetition() {
        byte[] bytes = valid36RowsCsv("wrong-competition");
        QuestionImportPreviewResponse preview = questionImportService.previewCompetitionImport(
                competitionId, bytes, "questions.csv", adminA);

        assertThatThrownBy(() -> questionImportService.confirmCompetitionImport(
                otherCompetitionId, bytes, "questions.csv", preview.token(), adminA))
                .isInstanceOfSatisfying(InvalidPreviewTokenException.class, exception ->
                        assertThat(exception.publicMessage()).contains("Preview the file again"));
        assertThat(countQuestionsInRounds(roundIds)).isZero();

        QuestionImportConfirmResponse confirmed = questionImportService.confirmCompetitionImport(
                competitionId, bytes, "questions.csv", preview.token(), adminA);
        assertThat(confirmed.importedCount()).isEqualTo(36);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private void insertAdmin(UUID id, String username, String displayName) {
        jdbcTemplate.update("""
                INSERT INTO admin_users (id, username, password_hash, display_name, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, 'ACTIVE', now(), now())
                """, id, username, "not-a-real-password-hash-for-integration-tests", displayName);
    }

    private UUID insertCompetitionWithRounds(String name, List<UUID> rounds) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at, global_paused)
                VALUES (?::uuid, ?, 'NOT_STARTED', now(), now(), false)
                """, id, name);
        for (int i = 0; i < rounds.size(); i++) {
            jdbcTemplate.update("""
                    INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                        created_at, updated_at)
                    VALUES (?::uuid, ?::uuid, ?, ?, 600, 'READY', now(), now())
                    """, rounds.get(i), id, i + 1, name + "-round-" + (i + 1));
        }
        return id;
    }

    private static String decodeBindingHash(String token) {
        String[] segments = token.split("\\.");
        return new String(Base64.getUrlDecoder().decode(segments[0]), StandardCharsets.UTF_8);
    }

    private static String csvField(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static String row(String roundLabel, String text, String difficulty, String contentType) {
        return String.join(",",
                csvField(roundLabel), csvField(text), csvField("1"), csvField("2"), csvField("3"), csvField("4"),
                csvField("A"), csvField(difficulty), csvField(contentType));
    }

    private byte[] valid36RowsCsv(String suffix) {
        StringBuilder csv = new StringBuilder(REQUIRED_HEADER).append("\n");
        for (int r = 1; r <= 4; r++) {
            for (int i = 0; i < 3; i++) {
                csv.append(row("ROUND_" + r, marker + " " + suffix + " r" + r + " easy " + i,
                        "EASY", "PLAIN_TEXT")).append("\n");
            }
            for (int i = 0; i < 3; i++) {
                csv.append(row("ROUND_" + r, marker + " " + suffix + " r" + r + " medium " + i,
                        "MEDIUM", "MARKDOWN")).append("\n");
            }
            for (int i = 0; i < 3; i++) {
                csv.append(row("ROUND_" + r, marker + " " + suffix + " r" + r + " hard " + i,
                        "HARD", "LATEX")).append("\n");
            }
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private long countQuestionsInRounds(List<UUID> rounds) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM round_questions WHERE round_id IN (?,?,?,?)",
                Long.class, rounds.get(0), rounds.get(1), rounds.get(2), rounds.get(3));
        return count == null ? 0 : count;
    }
}
