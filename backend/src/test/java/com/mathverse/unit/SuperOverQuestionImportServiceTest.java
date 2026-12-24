package com.mathverse.unit;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.InvalidPreviewTokenException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionStatus;
import com.mathverse.question.SuperOverQuestionImportConfirmResponse;
import com.mathverse.question.SuperOverQuestionImportPreviewResponse;
import com.mathverse.question.SuperOverQuestionImportService;
import com.mathverse.team.CsvPreviewToken;
import com.mathverse.team.CsvPreviewTokenService;
import com.mathverse.team.CsvValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatcher;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SuperOverQuestionImportServiceTest {

    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final String HEADER = "question_text,option_a,option_b,option_c,option_d,correct_answer,content_format";

    private static String csv(String... rows) {
        StringBuilder sb = new StringBuilder(HEADER).append("\n");
        for (String row : rows) {
            sb.append(row).append("\n");
        }
        return sb.toString();
    }

    private static final String ROW1 = "\"What is 2 + 2?\",\"3\",\"4\",\"5\",\"6\",\"B\",\"PLAIN_TEXT\"";
    private static final String ROW2 = "\"Solve $x^2 - 4 = 0$.\",\"$x = 2$\",\"$x = -2$\",\"$x = 4$\",\"$x = 0$\",\"A\",\"LATEX\"";
    private static final String ROW3 = "\"Which property says a(b + c) = ab + ac?\",\"Commutative\",\"Associative\",\"Distributive\",\"Identity\",\"C\",\"PLAIN_TEXT\"";
    private static final String ROW4 = "\"How many degrees in a right angle?\",\"45\",\"90\",\"180\",\"360\",\"B\",\"PLAIN_TEXT\"";
    private static final String ROW5 = "\"If $f(x)=x+1$, find $f(3)$.\",\"$4$\",\"$3$\",\"$2$\",\"$1$\",\"A\",\"LATEX\"";
    private static final String VALID_CSV = csv(ROW1, ROW2, ROW3, ROW4, ROW5);

    private AdminUser admin;
    private QuestionRepository questionRepository;
    private QuestionService questionService;
    private CsvPreviewTokenService previewTokenService;

    @BeforeEach
    void setUp() {
        admin = mock(AdminUser.class);
        when(admin.getId()).thenReturn(ADMIN_ID);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        questionRepository = mock(QuestionRepository.class);
        questionService = mock(QuestionService.class);
        previewTokenService = mock(CsvPreviewTokenService.class);
        lenient().doNothing().when(previewTokenService).consumePreviewToken(any(), eq(null), any(), any(), any());
        lenient().when(questionService.createQuestion(any(), any())).thenAnswer(invocation -> {
            Question q = mock(Question.class);
            when(q.getId()).thenReturn(UUID.randomUUID());
            when(q.getStatus()).thenReturn(QuestionStatus.DRAFT);
            return q;
        });
    }

    private SuperOverQuestionImportService service() {
        return new SuperOverQuestionImportService(questionRepository, questionService, previewTokenService);
    }

    private void activeBank(List<Question> existing) {
        when(questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER)).thenReturn(existing);
    }

    private static final ArgumentMatcher<QuestionInput> superOverInput = input ->
            input.questionScope() == QuestionScope.SUPER_OVER
                    && input.difficulty() == QuestionDifficulty.HARD
                    && input.points() == 0
                    && input.options().size() == 4
                    && input.roundId() == null;

    @Test
    void preview_validFiveRows_returnsValidPreviewAndIssuesToken() {
        activeBank(List.of());
        when(previewTokenService.issuePreviewToken(
                eq(com.mathverse.team.PreviewTokenScope.SUPER_OVER_IMPORT), eq(null), eq(ADMIN_ID), any(String.class)))
                .thenReturn(new CsvPreviewToken("preview-token-123", Instant.now().plusSeconds(900)));

        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                VALID_CSV.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isTrue();
        assertThat(response.rowCount()).isEqualTo(5);
        assertThat(response.validRowCount()).isEqualTo(5);
        assertThat(response.invalidRowCount()).isEqualTo(0);
        assertThat(response.token()).isEqualTo("preview-token-123");
        assertThat(response.expiresAt()).isNotNull();
        response.rows().forEach(row -> {
            assertThat(row.valid()).isTrue();
            assertThat(row.errors()).isEmpty();
            assertThat(row.points()).isEqualTo(0);
        });
        verify(previewTokenService).invalidateActivePreviewTokens(
                eq(com.mathverse.team.PreviewTokenScope.SUPER_OVER_IMPORT), eq(null), eq(ADMIN_ID));
    }

    @Test
    void preview_preservesLatexAndContentFormat() {
        activeBank(List.of());
        when(previewTokenService.issuePreviewToken(any(), eq(null), any(), any()))
                .thenReturn(new CsvPreviewToken("token", Instant.now().plusSeconds(900)));

        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                VALID_CSV.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isTrue();
        assertThat(response.rows().get(1).contentFormat()).isEqualTo("LATEX");
        assertThat(response.rows().get(1).questionText()).contains("$x^2");
    }

    @Test
    void preview_fourRows_rejectsNotExactlyFive() {
        activeBank(List.of());
        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                csv(ROW1, ROW2, ROW3, ROW4).getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isFalse();
        assertThat(response.errors())
                .anyMatch(e -> e.message().contains("exactly 5 Super Over questions"));
        assertThat(response.token()).isNull();
    }

    @Test
    void preview_duplicateQuestionWithinFile_rejects() {
        activeBank(List.of());
        String dup = csv(ROW1, ROW2, ROW3, ROW1, ROW5);
        when(previewTokenService.issuePreviewToken(any(), eq(null), any(), any()))
                .thenReturn(new CsvPreviewToken("token", Instant.now().plusSeconds(900)));

        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                dup.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isFalse();
        assertThat(response.errors()).anyMatch(e -> e.message().contains("Duplicate question in file"));
    }

    @Test
    void preview_duplicateAgainstExistingActiveSuperOver_rejects() {
        Question existing = mock(Question.class);
        when(existing.getQuestionText()).thenReturn("What is 2 + 2?");
        when(existing.getStatus()).thenReturn(QuestionStatus.DRAFT);
        activeBank(List.of(existing));

        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                VALID_CSV.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isFalse();
        assertThat(response.errors()).anyMatch(e -> e.message().contains("already exists in the bank"));
    }

    @Test
    void preview_archivedExistingQuestion_isNotDuplicate() {
        Question archived = mock(Question.class);
        when(archived.getQuestionText()).thenReturn("What is 2 + 2?");
        when(archived.getStatus()).thenReturn(QuestionStatus.ARCHIVED);
        activeBank(List.of(archived));
        when(previewTokenService.issuePreviewToken(any(), eq(null), any(), any()))
                .thenReturn(new CsvPreviewToken("token", Instant.now().plusSeconds(900)));

        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                VALID_CSV.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isTrue();
    }

    @Test
    void preview_badContentFormat_marksRowInvalid() {
        activeBank(List.of());
        String bad = csv("\"What is 2 + 2?\",\"3\",\"4\",\"5\",\"6\",\"B\",\"BOGUS\"", ROW2, ROW3, ROW4, ROW5);

        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                bad.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isFalse();
        assertThat(response.validRowCount()).isEqualTo(4);
        assertThat(response.invalidRowCount()).isEqualTo(1);
        assertThat(response.rows().get(0).errors()).anyMatch(e -> e.message().contains("content type"));
    }

    @Test
    void preview_badCorrectAnswer_marksRowInvalid() {
        activeBank(List.of());
        String bad = csv("\"What is 2 + 2?\",\"3\",\"4\",\"5\",\"6\",\"Z\",\"PLAIN_TEXT\"", ROW2, ROW3, ROW4, ROW5);

        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                bad.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isFalse();
        assertThat(response.rows().get(0).errors()).anyMatch(e -> e.message().contains("correct answer"));
    }

    @Test
    void preview_missingRequiredColumn_rejects() {
        activeBank(List.of());
        String noCorrect = HEADER.replace(",correct_answer,", ",") + "\n" + ROW1 + "\n" + ROW2 + "\n" + ROW3 + "\n" + ROW4 + "\n" + ROW5 + "\n";

        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                noCorrect.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isFalse();
        assertThat(response.errors()).anyMatch(e -> e.message().contains("correct_answer"));
        assertThat(response.token()).isNull();
    }

    @Test
    void preview_roundColumnRejected() {
        activeBank(List.of());
        String withRound = "round," + HEADER + "\n" + ROW1 + "\n" + ROW2 + "\n" + ROW3 + "\n" + ROW4 + "\n" + ROW5 + "\n";

        SuperOverQuestionImportPreviewResponse response = service().previewSuperOverImport(
                withRound.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", admin);

        assertThat(response.valid()).isFalse();
        assertThat(response.errors()).anyMatch(e -> e.message().contains("Unknown column"));
    }

    @Test
    void confirm_validToken_createsFiveDraftQuestions() {
        activeBank(List.of());

        SuperOverQuestionImportConfirmResponse response = service().confirmSuperOverImport(
                VALID_CSV.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", "preview-token-123", admin);

        assertThat(response.imported()).isTrue();
        assertThat(response.importedCount()).isEqualTo(5);
        assertThat(response.totalRowCount()).isEqualTo(5);
        assertThat(response.createdQuestionIds()).hasSize(5);
        verify(questionService, times(5)).createQuestion(any(), eq(admin));
        verify(questionService, atLeastOnce()).createQuestion(argThat(superOverInput), eq(admin));
    }

    @Test
    void confirm_bankOverflow_rejectsBeforeCreatingAnything() {
        Question existing = mock(Question.class);
        when(existing.getQuestionText()).thenReturn("Existing bank question");
        when(existing.getStatus()).thenReturn(QuestionStatus.DRAFT);
        activeBank(List.of(existing));

        assertThatThrownBy(() -> service().confirmSuperOverImport(
                VALID_CSV.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", "token", admin))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("cannot exceed 5 active questions");

        verify(questionService, never()).createQuestion(any(), any());
    }

    @Test
    void confirm_invalidPreviewToken_rejects() {
        doThrow(new InvalidPreviewTokenException("CSV preview token has expired"))
                .when(previewTokenService).consumePreviewToken(
                eq(com.mathverse.team.PreviewTokenScope.SUPER_OVER_IMPORT), eq(null), eq(ADMIN_ID),
                eq("stale-token"), any(String.class));

        assertThatThrownBy(() -> service().confirmSuperOverImport(
                VALID_CSV.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", "stale-token", admin))
                .isInstanceOf(InvalidPreviewTokenException.class);
        verify(questionService, never()).createQuestion(any(), any());
    }

    @Test
    void confirm_invalidRows_rejectsWithoutCreating() {
        activeBank(List.of());
        String bad = csv("\"What is 2 + 2?\",\"3\",\"4\",\"5\",\"6\",\"B\",\"BOGUS\"", ROW2, ROW3, ROW4, ROW5);

        assertThatThrownBy(() -> service().confirmSuperOverImport(
                bad.getBytes(java.nio.charset.StandardCharsets.UTF_8), "super.csv", "token", admin))
                .isInstanceOf(CsvValidationException.class);
        verify(questionService, never()).createQuestion(any(), any());
    }

    @Test
    void template_returnsXlsxBytes() {
        byte[] template = service().generateSampleTemplate();
        assertThat(template).isNotEmpty();
    }
}
