package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.round.Round;
import com.mathverse.round.RoundRepository;
import com.mathverse.team.CsvPreviewToken;
import com.mathverse.team.CsvPreviewTokenService;
import com.mathverse.team.CsvRowError;
import com.mathverse.team.CsvValidationException;
import com.mathverse.team.PreviewTokenScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuestionImportServiceTest {

    private static final String REQUIRED_HEADER =
            "round,question_text,option_a,option_b,option_c,option_d,correct_answer,difficulty,content_format";

    @Mock
    private QuestionRepository questionRepository;
    @Mock
    private RoundRepository roundRepository;
    @Mock
    private QuestionService questionService;
    @Mock
    private CsvPreviewTokenService previewTokenService;

    private QuestionImportService service;
    private AdminUser admin;
    private UUID adminId;
    private UUID competitionId;
    private final UUID round1Id = UUID.randomUUID();
    private final UUID round2Id = UUID.randomUUID();
    private final UUID round3Id = UUID.randomUUID();
    private final UUID round4Id = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new QuestionImportService(questionRepository, roundRepository, questionService, previewTokenService);
        admin = mock(AdminUser.class);
        adminId = UUID.randomUUID();
        lenient().when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        lenient().when(admin.getId()).thenReturn(adminId);
        competitionId = UUID.randomUUID();
        lenient().when(questionRepository.findByRoundId(any())).thenReturn(List.of());

        Round r1 = round(round1Id, 1);
        Round r2 = round(round2Id, 2);
        Round r3 = round(round3Id, 3);
        Round r4 = round(round4Id, 4);
        lenient().when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 1))
                .thenReturn(Optional.of(r1));
        lenient().when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 2))
                .thenReturn(Optional.of(r2));
        lenient().when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 3))
                .thenReturn(Optional.of(r3));
        lenient().when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 4))
                .thenReturn(Optional.of(r4));
        lenient().when(roundRepository.findByIdForUpdate(round1Id)).thenReturn(Optional.of(r1));
        lenient().when(roundRepository.findByIdForUpdate(round2Id)).thenReturn(Optional.of(r2));
        lenient().when(roundRepository.findByIdForUpdate(round3Id)).thenReturn(Optional.of(r3));
        lenient().when(roundRepository.findByIdForUpdate(round4Id)).thenReturn(Optional.of(r4));
        lenient().when(previewTokenService.issuePreviewToken(
                        eq(PreviewTokenScope.QUESTION_IMPORT), eq(competitionId), eq(adminId), any()))
                .thenReturn(new CsvPreviewToken("tok", Instant.now().plusSeconds(60)));
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static Round round(UUID id, int number) {
        Round r = mock(Round.class);
        lenient().when(r.getId()).thenReturn(id);
        lenient().when(r.getRoundNumber()).thenReturn((short) number);
        return r;
    }

    private static String csvField(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static String row(String roundLabel, String questionText, String a, String b, String c, String d,
                              String correct, String difficulty, String contentType) {
        return String.join(",",
                csvField(roundLabel), csvField(questionText), csvField(a), csvField(b), csvField(c), csvField(d),
                csvField(correct), csvField(difficulty), csvField(contentType));
    }

    private static byte[] csvBytes(String csv) {
        return csv.getBytes(StandardCharsets.UTF_8);
    }

    /** 36 valid rows: 9 per round, 3 EASY + 3 MEDIUM + 3 HARD in each. */
    private static String valid36RowsCsv() {
        StringBuilder csv = new StringBuilder(REQUIRED_HEADER).append("\n");
        for (int r = 1; r <= 4; r++) {
            for (int i = 0; i < 3; i++) {
                csv.append(row("ROUND_" + r, "Round " + r + " easy " + i, "1", "2", "3", "4", "A", "EASY", "PLAIN_TEXT"))
                        .append("\n");
            }
            for (int i = 0; i < 3; i++) {
                csv.append(row("ROUND_" + r, "Round " + r + " medium " + i, "1", "2", "3", "4", "B", "MEDIUM", "MARKDOWN"))
                        .append("\n");
            }
            for (int i = 0; i < 3; i++) {
                csv.append(row("ROUND_" + r, "Round " + r + " hard " + i, "1", "2", "3", "4", "C", "HARD", "LATEX"))
                        .append("\n");
            }
        }
        return csv.toString();
    }

    private QuestionImportPreviewResponse preview(String csv) {
        return service.previewCompetitionImport(competitionId, csvBytes(csv), "questions.csv", admin);
    }

    private static Set<String> errorFields(List<CsvRowError> errors) {
        return errors.stream().map(CsvRowError::field).collect(Collectors.toSet());
    }

    private static Question savedQuestion() {
        Question q = new Question();
        ReflectionTestUtils.setField(q, "id", UUID.randomUUID());
        return q;
    }

    // ------------------------------------------------------------------
    // Happy path: 36 questions grouped by round and difficulty
    // ------------------------------------------------------------------

    @Test
    void previewValid36Rows_returnsValidPreviewGroupedByRoundAndDifficulty() {
        QuestionImportPreviewResponse preview = preview(valid36RowsCsv());

        assertThat(preview.valid()).isTrue();
        assertThat(preview.errors()).isEmpty();
        assertThat(preview.rowCount()).isEqualTo(36);
        assertThat(preview.validRowCount()).isEqualTo(36);
        assertThat(preview.invalidRowCount()).isZero();
        assertThat(preview.token()).isEqualTo("tok");
        assertThat(preview.difficultyCounts()).containsEntry("EASY", 12).containsEntry("MEDIUM", 12).containsEntry("HARD", 12);

        assertThat(preview.roundGroups()).hasSize(4);
        for (int r = 1; r <= 4; r++) {
            final int roundNumber = r;
            QuestionImportServiceTest.RoundGroup group = group(preview, roundNumber);
            assertThat(group.roundNumber()).isEqualTo(roundNumber);
            assertThat(group.round()).isEqualTo("ROUND_" + roundNumber);
            assertThat(group.rowCount()).isEqualTo(9);
            assertThat(group.validRowCount()).isEqualTo(9);
            assertThat(group.invalidRowCount()).isZero();
            assertThat(group.easy()).isEqualTo(3);
            assertThat(group.medium()).isEqualTo(3);
            assertThat(group.hard()).isEqualTo(3);
            assertThat(group.rows()).allSatisfy(row -> assertThat(row.roundNumber()).isEqualTo(roundNumber));
            assertThat(group.rows()).allSatisfy(row -> assertThat(row.status()).isEqualTo("DRAFT"));
            assertThat(group.rows()).allSatisfy(row -> assertThat(row.points())
                    .isEqualTo(switch (row.difficulty()) {
                        case "EASY" -> 100;
                        case "MEDIUM" -> 150;
                        case "HARD" -> 200;
                        default -> throw new AssertionError();
                    }));
        }

        // every row carries its round
        assertThat(preview.rows()).hasSize(36);
        assertThat(preview.rows()).allSatisfy(row -> assertThat(row.round()).matches("ROUND_[1-4]"));
    }

    @Test
    void confirmsImportCreatesDraftQuestionsAssignedToTheirRounds() {
        when(questionService.createQuestion(any(QuestionInput.class), any(AdminUser.class))).thenReturn(savedQuestion());

        byte[] bytes = csvBytes(valid36RowsCsv());
        QuestionImportConfirmResponse result = service.confirmCompetitionImport(competitionId, bytes, "questions.csv",
                "token", admin);

        verify(previewTokenService).consumePreviewToken(
                eq(PreviewTokenScope.QUESTION_IMPORT), eq(competitionId), eq(adminId), eq("token"), any(String.class));
        assertThat(result.imported()).isTrue();
        assertThat(result.importedCount()).isEqualTo(36);
        assertThat(result.totalRowCount()).isEqualTo(36);
        assertThat(result.createdQuestionIds()).hasSize(36);
        assertThat(result.importedByRound()).containsEntry(1, 9).containsEntry(2, 9).containsEntry(3, 9).containsEntry(4, 9);

        ArgumentCaptor<QuestionInput> inputCaptor = ArgumentCaptor.forClass(QuestionInput.class);
        verify(questionService, org.mockito.Mockito.times(36)).createQuestion(inputCaptor.capture(), any(AdminUser.class));
        List<QuestionInput> inputs = inputCaptor.getAllValues();

        for (int r = 1; r <= 4; r++) {
            final int roundNumber = r;
            List<QuestionInput> roundInputs = inputs.stream()
                    .filter(input -> input.roundId().equals(roundIdFor(roundNumber))).toList();
            assertThat(roundInputs).hasSize(9);
            assertThat(roundInputs).allSatisfy(input -> {
                assertThat(input.questionScope()).isEqualTo(QuestionScope.MAIN);
                assertThat(input.options()).hasSize(4);
                assertThat(input.options().stream().filter(QuestionInput.QuestionOptionInput::isCorrect).count()).isEqualTo(1);
                assertThat(input.options().stream().map(QuestionInput.QuestionOptionInput::optionLabel).toList())
                        .containsExactly(OptionLabel.A, OptionLabel.B, OptionLabel.C, OptionLabel.D);
                int expected = switch (input.difficulty()) {
                    case EASY -> 100;
                    case MEDIUM -> 150;
                    case HARD -> 200;
                };
                assertThat(input.points()).isEqualTo(expected);
            });
            long easy = roundInputs.stream().filter(i -> i.difficulty() == QuestionDifficulty.EASY).count();
            long medium = roundInputs.stream().filter(i -> i.difficulty() == QuestionDifficulty.MEDIUM).count();
            long hard = roundInputs.stream().filter(i -> i.difficulty() == QuestionDifficulty.HARD).count();
            assertThat(easy).isEqualTo(3);
            assertThat(medium).isEqualTo(3);
            assertThat(hard).isEqualTo(3);
        }

        verify(questionRepository, org.mockito.Mockito.atLeastOnce()).save(any(Question.class));
        // No round / competition state is modified by import.
        verify(roundRepository, never()).save(any());
    }

    private UUID roundIdFor(int roundNumber) {
        return switch (roundNumber) {
            case 1 -> round1Id;
            case 2 -> round2Id;
            case 3 -> round3Id;
            case 4 -> round4Id;
            default -> throw new AssertionError();
        };
    }

    @Test
    void confirmRejectsInvalidFileWithPerRowReasonsAndImportsNothing() {
        String csv = REQUIRED_HEADER + "\n"
                + row("ROUND_1", "Good", "1", "2", "3", "4", "A", "EASY", "PLAIN_TEXT") + "\n"
                + row("ROUND_1", "Bad", "1", "2", "3", "4", "A", "BOGUS", "PLAIN_TEXT"); // invalid difficulty
        byte[] bytes = csvBytes(csv);

        assertThatThrownBy(() -> service.confirmCompetitionImport(competitionId, bytes, "q.csv", "token", admin))
                .isInstanceOfSatisfying(CsvValidationException.class, ex -> {
                    assertThat(ex.getErrors()).isNotEmpty();
                    assertThat(ex.getErrors().stream().anyMatch(e -> e.field().equals("difficulty"))).isTrue();
                });
        verify(questionService, never()).createQuestion(any(), any());
    }

    @Test
    void confirmVerifiesTokenBeforeImport() {
        byte[] bytes = csvBytes(REQUIRED_HEADER);
        org.mockito.Mockito.doThrow(new com.mathverse.common.InvalidPreviewTokenException("bad token"))
                .when(previewTokenService).consumePreviewToken(
                        eq(PreviewTokenScope.QUESTION_IMPORT), eq(competitionId), eq(adminId), any(), any());

        assertThatThrownBy(() -> service.confirmCompetitionImport(competitionId, bytes, "q.csv", "bogus", admin))
                .isInstanceOf(com.mathverse.common.InvalidPreviewTokenException.class);
        verify(questionService, never()).createQuestion(any(), any());
    }

    @Test
    void previewInvalidatesPreviousPreviewBeforeValidatingNewFile() {
        preview(valid36RowsCsv());

        verify(previewTokenService).invalidateActivePreviewTokens(
                PreviewTokenScope.QUESTION_IMPORT, competitionId, adminId);
    }

    // ------------------------------------------------------------------
    // Round column validation
    // ------------------------------------------------------------------

    @Test
    void invalidRoundValueIsReportedPerRowAndNeverSilentlySkipped() {
        String csv = REQUIRED_HEADER + "\n"
                + row("EXTREME", "Q", "1", "2", "3", "4", "A", "EASY", "PLAIN_TEXT");
        QuestionImportPreviewResponse preview = preview(csv);

        assertThat(preview.valid()).isFalse();
        assertThat(preview.token()).isNull();
        QuestionImportRowView row = preview.rows().get(0);
        assertThat(row.valid()).isFalse();
        assertThat(row.roundNumber()).isNull();
        assertThat(errorFields(row.errors())).contains("round");
        assertThat(preview.errors()).allSatisfy(e -> assertThat(e.message()).isNotBlank());
    }

    @Test
    void missingRoundColumnIsReported() {
        String csv = "question_text,option_a,option_b,option_c,option_d,correct_answer,difficulty,content_format\n"
                + "\"ROUND_1\",\"Q\",\"1\",\"2\",\"3\",\"4\",\"A\",\"EASY\",\"PLAIN_TEXT\"";
        QuestionImportPreviewResponse preview = preview(csv);
        assertThat(preview.valid()).isFalse();
        assertThat(preview.errors().stream().anyMatch(e -> e.message().contains("Missing required column 'round'")))
                .isTrue();
    }

    @Test
    void roundNotPartOfCompetitionIsReportedPerRow() {
        // competition only has rounds 1-3 mocked; ROUND_4 resolves to empty
        lenient().when(roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) 4))
                .thenReturn(Optional.empty());
        String csv = REQUIRED_HEADER + "\n"
                + row("ROUND_4", "Q", "1", "2", "3", "4", "A", "EASY", "PLAIN_TEXT");
        QuestionImportPreviewResponse preview = preview(csv);

        assertThat(preview.valid()).isFalse();
        QuestionImportRowView row = preview.rows().get(0);
        assertThat(row.valid()).isFalse();
        assertThat(errorFields(row.errors())).contains("round");
        assertThat(preview.roundGroups()).hasSize(4);
        // The row targets ROUND_4 (parsed fine) but the round is not in the competition.
        assertThat(preview.roundGroups().get(3).rowCount()).isEqualTo(1);
        assertThat(preview.roundGroups().get(3).validRowCount()).isZero();
        assertThat(preview.roundGroups().get(3).invalidRowCount()).isEqualTo(1);
    }

    @Test
    void caseInsensitiveRoundLabelsAreAccepted() {
        String csv = REQUIRED_HEADER + "\n"
                + row("round_1", "Q1", "1", "2", "3", "4", "A", "EASY", "PLAIN_TEXT") + "\n"
                + row("Round_2", "Q2", "1", "2", "3", "4", "B", "MEDIUM", "PLAIN_TEXT");
        // rest of the 34 rows omitted on purpose -> incomplete file, but round values parse fine
        QuestionImportPreviewResponse preview = preview(csv);
        assertThat(preview.rows().get(0).round()).isEqualTo("ROUND_1");
        assertThat(preview.rows().get(0).roundNumber()).isEqualTo(1);
        assertThat(preview.rows().get(1).round()).isEqualTo("ROUND_2");
        assertThat(preview.rows().get(1).roundNumber()).isEqualTo(2);
    }

    // ------------------------------------------------------------------
    // Completeness: exactly 36 rows, 9 per round, 3-3-3 per round
    // ------------------------------------------------------------------

    @Test
    void incompleteFileIsRejectedWithClearRoundErrors() {
        // only 8 valid rows in ROUND_1, nothing else
        StringBuilder csv = new StringBuilder(REQUIRED_HEADER).append("\n");
        for (int i = 0; i < 8; i++) {
            csv.append(row("ROUND_1", "Easy " + i, "1", "2", "3", "4", "A", "EASY", "PLAIN_TEXT")).append("\n");
        }
        QuestionImportPreviewResponse preview = preview(csv.toString());

        assertThat(preview.valid()).isFalse();
        assertThat(preview.rowCount()).isEqualTo(8);
        assertThat(preview.roundGroups()).hasSize(4);
        assertThat(preview.roundGroups().get(0).rowCount()).isEqualTo(8);
        assertThat(preview.roundGroups().get(0).validRowCount()).isEqualTo(8);
        // file-level completeness errors
        assertThat(preview.errors()).anyMatch(e -> e.rowNumber() == null
                && e.field().equals("round")
                && e.message().contains("Round ROUND_1: expected 9 valid questions"));
        assertThat(preview.errors()).anyMatch(e -> e.rowNumber() == null
                && e.field().equals("file")
                && e.message().contains("exactly 36 questions"));
    }

    @Test
    void wrongDifficultyDistributionInARoundIsRejected() {
        // 9 rows in ROUND_1 but 9 EASY (not 3-3-3)
        StringBuilder csv = new StringBuilder(REQUIRED_HEADER).append("\n");
        for (int i = 0; i < 9; i++) {
            csv.append(row("ROUND_1", "Q" + i, "1", "2", "3", "4", "A", "EASY", "PLAIN_TEXT")).append("\n");
        }
        QuestionImportPreviewResponse preview = preview(csv.toString());
        assertThat(preview.valid()).isFalse();
        assertThat(preview.errors()).anyMatch(e -> e.rowNumber() == null
                && e.message().contains("Round ROUND_1: expected 9 valid questions")
                && e.message().contains("9 EASY + 0 MEDIUM + 0 HARD"));
    }

    @Test
    void duplicateRowsWithinFileAreRejected() {
        String csv = REQUIRED_HEADER + "\n"
                + row("ROUND_1", "What is 2 + 2?", "1", "4", "3", "5", "B", "EASY", "PLAIN_TEXT") + "\n"
                + row("ROUND_1", "what   is 2 + 2?", "1", "4", "3", "5", "B", "EASY", "PLAIN_TEXT");
        QuestionImportPreviewResponse preview = preview(csv);
        assertThat(preview.valid()).isFalse();
        assertThat(errorFields(preview.rows().get(1).errors())).contains("duplicate");
        assertThat(preview.rows().get(0).valid()).isTrue();
    }

    @Test
    void duplicateAgainstExistingRoundQuestionsIsRejected() {
        Question existing = savedQuestion();
        existing.setQuestionScope(QuestionScope.MAIN);
        existing.setQuestionText("What is 2 + 2?");
        existing.setStatus(QuestionStatus.DRAFT);
        existing.setDifficulty(QuestionDifficulty.EASY);
        lenient().when(questionRepository.findByRoundId(round1Id)).thenReturn(List.of(existing));

        String csv = REQUIRED_HEADER + "\n"
                + row("ROUND_1", "what is  2 + 2?", "1", "4", "3", "5", "B", "EASY", "PLAIN_TEXT");
        QuestionImportPreviewResponse preview = preview(csv);
        assertThat(errorFields(preview.rows().get(0).errors())).contains("duplicate");
    }

    @Test
    void archivedExistingQuestionsDoNotBlockDuplicates() {
        Question archived = savedQuestion();
        archived.setQuestionScope(QuestionScope.MAIN);
        archived.setQuestionText("What is 2 + 2?");
        archived.setStatus(QuestionStatus.ARCHIVED);
        archived.setDifficulty(QuestionDifficulty.EASY);
        lenient().when(questionRepository.findByRoundId(round1Id)).thenReturn(List.of(archived));

        String csv = REQUIRED_HEADER + "\n"
                + row("ROUND_1", "What is 2 + 2?", "1", "4", "3", "5", "B", "EASY", "PLAIN_TEXT");
        QuestionImportPreviewResponse preview = preview(csv);
        // 35 remaining rows missing -> incomplete, but no duplicate error for this row
        assertThat(preview.rows().get(0).errors().stream()
                .noneMatch(e -> e.field().equals("duplicate"))).isTrue();
    }

    // ------------------------------------------------------------------
    // Per-row validation: invalid rows returned with reasons, never skipped
    // ------------------------------------------------------------------

    @Test
    void invalidRowsAreReturnedWithReasonsAndNeverSilentlySkipped() {
        String csv = REQUIRED_HEADER + "\n"
                + row("ROUND_1", "", "1", "", "3", "4", "A", "EASY", "PLAIN_TEXT") + "\n"      // blank question + blank option
                + row("ROUND_1", "Q2", "1", "2", "3", "4", "A,B", "EASY", "PLAIN_TEXT") + "\n" // two correct
                + row("ROUND_1", "Q3", "1", "2", "3", "4", "E", "EASY", "PLAIN_TEXT") + "\n"   // invalid correct answer
                + row("ROUND_1", "Q4", "1", "2", "3", "4", "A", "EXTREME", "PLAIN_TEXT") + "\n"// invalid difficulty
                + row("ROUND_1", "Q5", "1", "2", "3", "4", "A", "EASY", "RICHTEXT") + "\n"     // invalid content type
                + row("ROUND_1", "Q6", "1", "2", "3", "4", "A", "", "PLAIN_TEXT") + "\n"       // missing difficulty
                + row("ROUND_1", "Q7", "1", "2", "3", "4", "A", "EASY", "");                   // missing content type
        QuestionImportPreviewResponse preview = preview(csv);

        assertThat(preview.valid()).isFalse();
        assertThat(preview.rowCount()).isEqualTo(7);
        assertThat(preview.rows()).hasSize(7);
        assertThat(preview.invalidRowCount()).isEqualTo(7);
        assertThat(preview.token()).isNull();

        assertThat(errorFields(preview.rows().get(0).errors())).contains("question_text", "option_b");
        assertThat(errorFields(preview.rows().get(1).errors())).contains("correct_answer");
        assertThat(errorFields(preview.rows().get(2).errors())).contains("correct_answer");
        assertThat(errorFields(preview.rows().get(3).errors())).contains("difficulty");
        assertThat(errorFields(preview.rows().get(4).errors())).contains("content_format");
        assertThat(errorFields(preview.rows().get(5).errors())).contains("difficulty");
        assertThat(errorFields(preview.rows().get(6).errors())).contains("content_format");

        assertThat(preview.errors()).allSatisfy(e -> assertThat(e.message()).isNotBlank());
        // Each of the 7 invalid rows carries per-row reasons; file-level completeness errors use rowNumber null.
        assertThat(preview.errors().stream()
                .filter(e -> e.rowNumber() != null)
                .map(CsvRowError::rowNumber)
                .distinct())
                .containsExactly(2, 3, 4, 5, 6, 7, 8);
    }

    @Test
    void unknownColumnsAndMissingRequiredColumnsAreReported() {
        String csv = REQUIRED_HEADER + ",bogus_col\n"
                + row("ROUND_1", "Q", "1", "2", "3", "4", "A", "EASY", "PLAIN_TEXT") + ",x";
        QuestionImportPreviewResponse preview = preview(csv);
        assertThat(preview.valid()).isFalse();
        assertThat(preview.errors().stream().anyMatch(e -> e.message().contains("Unknown column 'bogus_col'")))
                .isTrue();

        String missing = "round,question_text,option_a,option_b,option_c,option_d,correct_answer,difficulty\n"
                + "\"ROUND_1\",\"Q\",\"1\",\"2\",\"3\",\"4\",\"A\",\"EASY\"";
        QuestionImportPreviewResponse p2 = preview(missing);
        assertThat(p2.valid()).isFalse();
        assertThat(p2.errors().stream().anyMatch(e -> e.message().contains("Missing required column 'content_format'")))
                .isTrue();
    }

    @Test
    void malformedCsvIsReportedAtFileLevel() {
        QuestionImportPreviewResponse preview = preview(REQUIRED_HEADER + "\n\"unclosed,1,2,3,4,A,EASY,PLAIN_TEXT");
        assertThat(preview.valid()).isFalse();
        assertThat(preview.errors()).isNotEmpty();
        assertThat(preview.errors().get(0).message()).contains("Malformed file");
    }

    // ------------------------------------------------------------------
    // File checks
    // ------------------------------------------------------------------

    @Test
    void rejectsUnsupportedFileTypes() {
        assertThatThrownBy(() -> service.previewCompetitionImport(competitionId, csvBytes("x"), "questions.xls", admin))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining(".xlsx or .csv");
        assertThatThrownBy(() -> service.previewCompetitionImport(competitionId, csvBytes("x"), "questions.txt", admin))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> service.previewCompetitionImport(competitionId, csvBytes("x"), null, admin))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void emptyFileIsReportedAsInvalidPreview() {
        QuestionImportPreviewResponse preview = service.previewCompetitionImport(competitionId, new byte[0], "q.csv", admin);
        assertThat(preview.valid()).isFalse();
        assertThat(preview.errors()).isNotEmpty();
    }

    @Test
    void invalidUtf8CsvIsReported() {
        byte[] bad = new byte[]{(byte) 0xC3, (byte) 0x28};
        QuestionImportPreviewResponse preview = service.previewCompetitionImport(competitionId, bad, "q.csv", admin);
        assertThat(preview.valid()).isFalse();
        assertThat(preview.errors().get(0).message()).contains("UTF-8");
    }

    @Test
    void missingCompetitionIdIsRejected() {
        assertThatThrownBy(() -> service.previewCompetitionImport(null, csvBytes("x"), "q.csv", admin))
                .isInstanceOf(InvalidRequestException.class).hasMessageContaining("competitionId");
    }

    @Test
    void inactiveAdminIsRejected() {
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        assertThatThrownBy(() -> service.previewCompetitionImport(competitionId, csvBytes("x"), "q.csv", inactive))
                .isInstanceOf(com.mathverse.common.ForbiddenOperationException.class);
    }

    // ------------------------------------------------------------------
    // Local test view of a round group (avoids exposing internal record in assertions)
    // ------------------------------------------------------------------

    private static QuestionImportServiceTest.RoundGroup group(QuestionImportPreviewResponse preview, int roundNumber) {
        return new QuestionImportServiceTest.RoundGroup(
                preview.roundGroups().stream()
                        .filter(g -> g.roundNumber() == roundNumber)
                        .findFirst()
                        .orElseThrow());
    }

    static final class RoundGroup {
        private final RoundImportGroup delegate;

        RoundGroup(RoundImportGroup delegate) {
            this.delegate = delegate;
        }

        int roundNumber() { return delegate.roundNumber(); }
        String round() { return delegate.round(); }
        int rowCount() { return delegate.rowCount(); }
        int validRowCount() { return delegate.validRowCount(); }
        int invalidRowCount() { return delegate.invalidRowCount(); }
        int easy() { return delegate.easy(); }
        int medium() { return delegate.medium(); }
        int hard() { return delegate.hard(); }
        List<QuestionImportRowView> rows() { return delegate.rows(); }
    }
}
