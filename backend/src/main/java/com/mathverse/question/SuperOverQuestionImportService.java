package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidPreviewTokenException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.superover.SuperOverService;
import com.mathverse.team.CsvPreviewToken;
import com.mathverse.team.CsvPreviewTokenService;
import com.mathverse.team.CsvRowError;
import com.mathverse.team.PreviewTokenScope;
import com.mathverse.team.CsvValidationException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Dedicated Super Over question bulk import from a single CSV/Excel file.
 *
 * <p>Completely separate from the competition-wide {@link QuestionImportService}
 * (36 MAIN questions, one {@code round} column, per-round distribution). A Super
 * Over import has <b>no round column and no MAIN scope</b>: every row is scope
 * {@code QuestionScope#SUPER_OVER}, difficulty {@code QuestionDifficulty#HARD},
 * points {@code 0}, exactly four options with exactly one correct answer.
 *
 * <p>Exactly five questions per completed import. Preview-and-confirm reuses the
 * existing secure {@link CsvPreviewTokenService} lifecycle under the
 * {@link PreviewTokenScope#SUPER_OVER_IMPORT} scope (competition-scoped binding
 * is {@code null} because Super Over questions are independent master records,
 * not assigned to a competition or round). Confirmation creates {@code DRAFT}
 * questions through {@link QuestionService#createQuestion}; the Admin marks them
 * {@code READY} before they can be published one or two at a time.
 *
 * <p>Rules enforced: exactly 5 rows; every row validated before confirmation;
 * duplicates within the file and against existing active Super Over questions
 * rejected; bank overflow (more than 5 active Super Over questions) rejected;
 * LaTeX/KaTeX {@code content_format} supported; nothing is published or started.
 */
@Service
public class SuperOverQuestionImportService {

    public static final int MAX_FILE_SIZE_BYTES = 5 * 1024 * 1024;
    public static final int SUPER_OVER_QUESTION_COUNT = 5;
    public static final int OPTION_COUNT = 4;
    public static final String TEMPLATE_FILENAME = "mathverse-super-over-question-import-template.xlsx";
    public static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private static final String FIELD_QUESTION_TEXT = "question_text";
    private static final String FIELD_OPTION_A = "option_a";
    private static final String FIELD_OPTION_B = "option_b";
    private static final String FIELD_OPTION_C = "option_c";
    private static final String FIELD_OPTION_D = "option_d";
    private static final String FIELD_CORRECT_ANSWER = "correct_answer";
    private static final String FIELD_CONTENT_FORMAT = "content_format";
    private static final String FIELD_EXPLANATION = "explanation";
    private static final String FIELD_IMAGE_URL = "image_url";
    private static final String FIELD_IMAGE_ALT_TEXT = "image_alt_text";
    private static final String FIELD_OPTION_A_IMAGE_URL = "option_a_image_url";
    private static final String FIELD_OPTION_B_IMAGE_URL = "option_b_image_url";
    private static final String FIELD_OPTION_C_IMAGE_URL = "option_c_image_url";
    private static final String FIELD_OPTION_D_IMAGE_URL = "option_d_image_url";
    private static final String FIELD_ROUND = "round";
    private static final String FIELD_DIFFICULTY = "difficulty";
    private static final String FIELD_POINTS = "points";
    private static final String FIELD_DUPLICATE = "duplicate";
    private static final String FIELD_BANK = "bank";

    private static final List<String> REQUIRED_HEADERS = List.of(
            FIELD_QUESTION_TEXT,
            FIELD_OPTION_A,
            FIELD_OPTION_B,
            FIELD_OPTION_C,
            FIELD_OPTION_D,
            FIELD_CORRECT_ANSWER,
            FIELD_CONTENT_FORMAT
    );

    private static final List<String> OPTIONAL_HEADERS = List.of(
            FIELD_EXPLANATION,
            FIELD_IMAGE_URL,
            FIELD_IMAGE_ALT_TEXT,
            FIELD_OPTION_A_IMAGE_URL,
            FIELD_OPTION_B_IMAGE_URL,
            FIELD_OPTION_C_IMAGE_URL,
            FIELD_OPTION_D_IMAGE_URL
    );

    private static final List<String> OPTION_HEADERS = List.of(
            FIELD_OPTION_A, FIELD_OPTION_B, FIELD_OPTION_C, FIELD_OPTION_D
    );

    private static final Set<String> KNOWN_HEADERS = buildKnownHeaders();

    private static final OptionLabel[] OPTION_LABELS = OptionLabel.values();

    private final QuestionRepository questionRepository;
    private final QuestionService questionService;
    private final CsvPreviewTokenService previewTokenService;

    @Autowired
    public SuperOverQuestionImportService(
            QuestionRepository questionRepository,
            QuestionService questionService,
            CsvPreviewTokenService previewTokenService
    ) {
        this.questionRepository = Objects.requireNonNull(questionRepository, "questionRepository must not be null");
        this.questionService = Objects.requireNonNull(questionService, "questionService must not be null");
        this.previewTokenService = Objects.requireNonNull(previewTokenService, "previewTokenService must not be null");
    }

    // ------------------------------------------------------------------
    // Preview (Super Over)
    // ------------------------------------------------------------------

    @Transactional
    public SuperOverQuestionImportPreviewResponse previewSuperOverImport(
            byte[] content,
            String originalFilename,
            AdminUser actingAdmin
    ) {
        requireActiveAdmin(actingAdmin);

        // Any new preview attempt supersedes earlier previews for this admin
        // and scope, even if the new file does not produce a token.
        previewTokenService.invalidateActivePreviewTokens(
                PreviewTokenScope.SUPER_OVER_IMPORT, null, actingAdmin.getId());

        byte[] safeContent = content == null ? new byte[0] : content;
        SuperOverImportValidation validation = validateSuperOver(safeContent, originalFilename);

        String fileHash = sha256Hex(safeContent);
        String token = null;
        Instant expiresAt = null;
        if (validation.valid()) {
            CsvPreviewToken previewToken = previewTokenService.issuePreviewToken(
                    PreviewTokenScope.SUPER_OVER_IMPORT,
                    null,
                    actingAdmin.getId(),
                    superOverPreviewTokenBinding(safeContent));
            token = previewToken.token();
            expiresAt = previewToken.expiresAt();
        }

        int validRows = (int) validation.rows().stream().filter(SuperOverQuestionImportRowView::valid).count();
        return new SuperOverQuestionImportPreviewResponse(
                fileHash,
                token,
                expiresAt,
                validation.rows().size(),
                validRows,
                validation.rows().size() - validRows,
                validation.valid(),
                validation.rows(),
                validation.errors()
        );
    }

    // ------------------------------------------------------------------
    // Confirm (Super Over)
    // ------------------------------------------------------------------

    @Transactional
    public SuperOverQuestionImportConfirmResponse confirmSuperOverImport(
            byte[] content,
            String originalFilename,
            String token,
            AdminUser actingAdmin
    ) {
        requireActiveAdmin(actingAdmin);

        byte[] safeContent = content == null ? new byte[0] : content;
        // Validate + consume the exact persisted preview for this admin and
        // scope before creating anything. The token is never regenerated or
        // silently replaced on confirmation.
        previewTokenService.consumePreviewToken(
                PreviewTokenScope.SUPER_OVER_IMPORT,
                null,
                actingAdmin.getId(),
                token,
                superOverPreviewTokenBinding(safeContent));

        SuperOverImportValidation validation = validateSuperOver(safeContent, originalFilename);
        if (!validation.valid()) {
            throw new CsvValidationException(validation.errors());
        }

        // Bank overflow: exactly five new active Super Over questions must fit
        // into the maximum of five active Super Over questions.
        long activeSuperOverCount = questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER).stream()
                .filter(q -> q.getStatus() != QuestionStatus.ARCHIVED)
                .count();
        if (activeSuperOverCount + SUPER_OVER_QUESTION_COUNT > SuperOverService.SUPER_OVER_QUESTION_COUNT) {
            throw new InvalidStateTransitionException(
                    "Super Over question bank cannot exceed 5 active questions: "
                            + activeSuperOverCount + " active, import would add "
                            + SUPER_OVER_QUESTION_COUNT);
        }

        int imported = 0;
        List<UUID> createdQuestionIds = new ArrayList<>();
        for (PreparedQuestion prepared : validation.prepared()) {
            Question created = questionService.createQuestion(prepared.input(), actingAdmin);
            created.setExplanation(prepared.explanation());
            questionRepository.save(created);
            createdQuestionIds.add(created.getId());
            imported++;
        }
        return new SuperOverQuestionImportConfirmResponse(true, imported, validation.rows().size(), createdQuestionIds);
    }

    // ------------------------------------------------------------------
    // Validation pipeline (Super Over)
    // ------------------------------------------------------------------

    private SuperOverImportValidation validateSuperOver(byte[] content, String originalFilename) {
        List<CsvRowError> fileErrors = new ArrayList<>();

        if (content.length == 0) {
            fileErrors.add(error(null, FIELD_FILE, "File must not be empty"));
            return invalid(fileErrors);
        }
        if (content.length > MAX_FILE_SIZE_BYTES) {
            fileErrors.add(error(null, FIELD_FILE, "File exceeds the maximum allowed size of 5MB"));
            return invalid(fileErrors);
        }
        String extension = extensionOf(originalFilename);
        if (!extension.equals("csv") && !extension.equals("xlsx")) {
            throw new InvalidRequestException("Only .xlsx or .csv files are supported");
        }

        List<SourceRow> sourceRows;
        try {
            sourceRows = readSourceRows(content, extension);
        } catch (CsvFormatException exception) {
            fileErrors.add(error(1, FIELD_HEADER, "Malformed file: " + exception.getMessage()));
            return invalid(fileErrors);
        } catch (CharacterCodingException exception) {
            fileErrors.add(error(null, FIELD_FILE, "CSV file must be valid UTF-8"));
            return invalid(fileErrors);
        } catch (IOException exception) {
            fileErrors.add(error(null, FIELD_FILE, "File could not be read; it may be corrupt or not a valid "
                    + extension + " file"));
            return invalid(fileErrors);
        }

        if (sourceRows.isEmpty()) {
            fileErrors.add(error(null, FIELD_FILE, "File must not be empty"));
            return invalid(fileErrors);
        }

        // ---- Header -------------------------------------------------------
        SourceRow headerRow = sourceRows.get(0);
        List<String> rawHeader = headerRow.cells();
        List<String> header = new ArrayList<>();
        Map<String, Integer> columnIndex = new HashMap<>();
        boolean headerValid = true;

        for (int i = 0; i < rawHeader.size(); i++) {
            String name = canonicalizeHeader(rawHeader.get(i), i == 0);
            header.add(name);
            if (name.isBlank()) {
                fileErrors.add(error(headerRow.rowNumber(), FIELD_HEADER,
                        "Header column " + (i + 1) + " is blank; unknown columns are not allowed"));
                headerValid = false;
            } else if (!KNOWN_HEADERS.contains(name)) {
                fileErrors.add(error(headerRow.rowNumber(), FIELD_HEADER,
                        "Unknown column '" + rawHeader.get(i).trim() + "'; nothing in the file is silently skipped. "
                                + "Required columns: " + String.join(",", REQUIRED_HEADERS)
                                + "; optional columns: " + String.join(",", OPTIONAL_HEADERS)));
                headerValid = false;
            } else if (columnIndex.putIfAbsent(name, i) != null) {
                fileErrors.add(error(headerRow.rowNumber(), FIELD_HEADER, "Duplicate column '" + name + "'"));
                headerValid = false;
            }
        }
        for (String required : REQUIRED_HEADERS) {
            if (!columnIndex.containsKey(required)) {
                fileErrors.add(error(headerRow.rowNumber(), FIELD_HEADER,
                        "Missing required column '" + required + "'; required columns: "
                                + String.join(",", REQUIRED_HEADERS)));
                headerValid = false;
            }
        }

        List<SourceRow> dataRows = new ArrayList<>();
        for (int i = 1; i < sourceRows.size(); i++) {
            dataRows.add(sourceRows.get(i));
        }

        if (dataRows.isEmpty()) {
            fileErrors.add(error(headerRow.rowNumber(), FIELD_HEADER,
                    "File must contain a header row and at least one question row"));
            return invalidWithErrors(fileErrors, List.of());
        }

        // ---- Existing non-archived Super Over questions -------------------
        Set<String> existingQuestionKeys = new HashSet<>();
        for (Question question : questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER)) {
            if (question == null || question.getStatus() == QuestionStatus.ARCHIVED) {
                continue;
            }
            String key = normalizeQuestionKey(question.getQuestionText());
            if (!key.isBlank()) {
                existingQuestionKeys.add(key);
            }
        }

        // ---- Per-row validation -------------------------------------------
        int nCols = rawHeader.size();
        List<RowAccumulator> accumulators = new ArrayList<>();
        for (SourceRow source : dataRows) {
            accumulators.add(validateRow(source, columnIndex, nCols, headerValid, existingQuestionKeys));
        }

        // Duplicate detection within file
        Map<String, Integer> firstSeenInFile = new LinkedHashMap<>();
        for (RowAccumulator row : accumulators) {
            String key = normalizeQuestionKey(row.questionText);
            if (key.isBlank()) {
                continue;
            }
            Integer firstRow = firstSeenInFile.putIfAbsent(key, row.rowNumber);
            if (firstRow != null) {
                row.addError(FIELD_DUPLICATE,
                        "Duplicate question in file: same question text already appears on row " + firstRow);
            }
        }

        // ---- Build output + prepared questions ----------------------------
        List<CsvRowError> allErrors = new ArrayList<>(fileErrors);
        List<SuperOverQuestionImportRowView> rows = new ArrayList<>();
        List<PreparedQuestion> prepared = new ArrayList<>();

        for (RowAccumulator row : accumulators) {
            for (CsvRowError rowError : row.errors) {
                allErrors.add(error(row.rowNumber, rowError.field(), rowError.message()));
            }
            boolean valid = row.errors.isEmpty();
            ContentFormat contentFormat = row.contentFormat == null ? ContentFormat.PLAIN_TEXT : row.contentFormat;
            String correctAnswer = row.correctAnswer == null ? row.correctAnswerRaw : row.correctAnswer.name();
            rows.add(new SuperOverQuestionImportRowView(
                    row.rowNumber,
                    row.questionText,
                    List.copyOf(row.options),
                    correctAnswer == null ? "" : correctAnswer,
                    row.contentFormat == null ? row.contentFormatRaw : row.contentFormat.name(),
                    row.explanation == null ? "" : row.explanation,
                    row.imageUrl == null ? "" : row.imageUrl,
                    row.imageAltText == null ? "" : row.imageAltText,
                    List.copyOf(row.optionImageUrls),
                    0,
                    SuperOverQuestionImportRowView.STATUS_DRAFT,
                    valid,
                    List.copyOf(row.errors)
            ));
            if (valid) {
                prepared.add(toPreparedQuestion(row, contentFormat));
            }
        }

        // Exactly five questions required.
        if (accumulators.size() != SUPER_OVER_QUESTION_COUNT) {
            allErrors.add(error(null, FIELD_FILE,
                    "File must contain exactly " + SUPER_OVER_QUESTION_COUNT + " Super Over questions, "
                            + "found " + accumulators.size()));
        }
        boolean valid = allErrors.isEmpty() && prepared.size() == SUPER_OVER_QUESTION_COUNT && !accumulators.isEmpty();
        return new SuperOverImportValidation(rows, allErrors, prepared, valid);
    }

    private RowAccumulator validateRow(
            SourceRow source,
            Map<String, Integer> columnIndex,
            int nCols,
            boolean headerValid,
            Set<String> existingQuestionKeys
    ) {
        int rowNumber = source.rowNumber();
        RowAccumulator row = new RowAccumulator(rowNumber);
        List<String> cells = source.cells() == null ? List.of() : source.cells();

        int lastNonBlank = lastNonBlankCellIndex(cells);
        if (lastNonBlank >= nCols) {
            row.addError(FIELD_ROW, "Row has extra value in column " + (lastNonBlank + 1)
                    + "; header only has " + nCols + " column(s); extra data would not match any column");
        }

        boolean rowBlank = lastNonBlank < 0;

        // A Super Over import has NO round column; any round/difficulty/points
        // column present in the file is not part of this import schema.
        if (columnIndex.containsKey(FIELD_ROUND)) {
            String roundRaw = readCell(cells, columnIndex.get(FIELD_ROUND)).trim();
            if (!roundRaw.isBlank()) {
                row.addError(FIELD_ROUND, "Super Over import must not contain a round column");
            }
        }

        String questionText = readCell(cells, columnIndex.getOrDefault(FIELD_QUESTION_TEXT, -1)).trim();
        row.questionText = questionText;

        for (int i = 0; i < OPTION_COUNT; i++) {
            String value = readCell(cells, columnIndex.getOrDefault(OPTION_HEADERS.get(i), -1));
            row.options.set(i, value.trim());
        }

        String correctRaw = readCell(cells, columnIndex.getOrDefault(FIELD_CORRECT_ANSWER, -1)).trim();
        row.correctAnswerRaw = correctRaw;

        String contentRaw = readCell(cells, columnIndex.getOrDefault(FIELD_CONTENT_FORMAT, -1)).trim();
        row.contentFormatRaw = contentRaw;

        String explanationRaw = readCell(cells, columnIndex.getOrDefault(FIELD_EXPLANATION, -1)).trim();
        row.explanation = explanationRaw.isBlank() ? null : explanationRaw;

        String imageUrlRaw = readCell(cells, columnIndex.getOrDefault(FIELD_IMAGE_URL, -1)).trim();
        row.imageUrl = validateImageUrl(FIELD_IMAGE_URL, imageUrlRaw, row);

        String imageAltRaw = readCell(cells, columnIndex.getOrDefault(FIELD_IMAGE_ALT_TEXT, -1)).trim();
        if (!imageAltRaw.isBlank()) {
            if (imageAltRaw.codePointCount(0, imageAltRaw.length()) > 500) {
                row.addError(FIELD_IMAGE_ALT_TEXT, FIELD_IMAGE_ALT_TEXT + " must not exceed 500 characters");
            } else {
                row.imageAltText = imageAltRaw;
            }
        }

        for (int i = 0; i < OPTION_COUNT; i++) {
            String optionImageRaw = readCell(cells,
                    columnIndex.getOrDefault(OPTION_HEADERS.get(i) + "_image_url", -1)).trim();
            String value = validateImageUrl(OPTION_HEADERS.get(i) + "_image_url", optionImageRaw, row);
            row.optionImageUrls.set(i, value == null ? "" : value);
        }

        if (headerValid) {
            // Required fields
            if (questionText.isBlank()) {
                row.addError(FIELD_QUESTION_TEXT, FIELD_QUESTION_TEXT + " is required");
            }
            for (int i = 0; i < OPTION_COUNT; i++) {
                String optionField = OPTION_HEADERS.get(i);
                if (row.options.get(i).isBlank()) {
                    row.addError(optionField, optionField + " is required");
                }
            }

            // Correct answer
            if (correctRaw.isBlank()) {
                row.addError(FIELD_CORRECT_ANSWER, FIELD_CORRECT_ANSWER + " is required");
            } else {
                OptionLabel correct = resolveCorrectAnswer(correctRaw, row.options, row);
                row.correctAnswer = correct;
                if (correct == null && row.errors.stream().noneMatch(
                        e -> e.field().equals(FIELD_CORRECT_ANSWER))) {
                    row.addError(FIELD_CORRECT_ANSWER, correctAnswerError(correctRaw));
                }
            }

            // Content type
            if (contentRaw.isBlank()) {
                row.addError(FIELD_CONTENT_FORMAT, FIELD_CONTENT_FORMAT + " is required");
            } else {
                String normalized = contentRaw.toUpperCase(Locale.ROOT);
                try {
                    row.contentFormat = ContentFormat.valueOf(normalized);
                } catch (IllegalArgumentException exception) {
                    row.addError(FIELD_CONTENT_FORMAT, "Invalid content type '" + contentRaw
                            + "'; expected PLAIN_TEXT, MARKDOWN, or LATEX");
                }
            }
        }

        // Duplicate options within the question
        Set<String> seenOptionKeys = new HashSet<>();
        for (int i = 0; i < OPTION_COUNT; i++) {
            String value = row.options.get(i);
            if (value.isBlank()) {
                continue;
            }
            String key = normalizeOptionKey(value);
            if (!key.isBlank() && !seenOptionKeys.add(key)) {
                row.addError(OPTION_HEADERS.get(i),
                        "Duplicate option text in question: '" + value + "' duplicates another option");
            }
        }

        // Duplicate against existing active Super Over questions
        if (headerValid && !questionText.isBlank()) {
            String key = normalizeQuestionKey(questionText);
            if (!key.isBlank() && existingQuestionKeys.contains(key)) {
                row.addError(FIELD_DUPLICATE, "Duplicate question: this Super Over question already exists in the bank");
            }
        }

        if (rowBlank) {
            // A blank physical row inside the file is invalid, not skipped.
        }

        return row;
    }

    private PreparedQuestion toPreparedQuestion(RowAccumulator row, ContentFormat contentFormat) {
        List<QuestionInput.QuestionOptionInput> options = new ArrayList<>();
        OptionLabel correct = row.correctAnswer == null ? OptionLabel.A : row.correctAnswer;
        for (int i = 0; i < OPTION_COUNT; i++) {
            OptionLabel label = OPTION_LABELS[i];
            String optionImageUrl = row.optionImageUrls.get(i);
            options.add(new QuestionInput.QuestionOptionInput(
                    label,
                    row.options.get(i).trim(),
                    contentFormat,
                    optionImageUrl.isBlank() ? null : optionImageUrl,
                    null,
                    label == correct
            ));
        }
        QuestionInput input = new QuestionInput(
                null,
                QuestionScope.SUPER_OVER,
                row.questionText.trim(),
                contentFormat,
                row.imageUrl,
                row.imageAltText,
                QuestionDifficulty.HARD,
                0,
                options
        );
        return new PreparedQuestion(input, row.explanation);
    }

    // ------------------------------------------------------------------
    // Correct answer resolution
    // ------------------------------------------------------------------

    private static OptionLabel resolveCorrectAnswer(String raw, List<String> options, RowAccumulator row) {
        String trimmed = raw.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);

        for (OptionLabel label : OPTION_LABELS) {
            if (label.name().equals(upper)) {
                return label;
            }
        }
        if (upper.length() == 1 && upper.charAt(0) >= '1' && upper.charAt(0) <= '4') {
            return OPTION_LABELS[upper.charAt(0) - '1'];
        }
        String key = normalizeOptionKey(trimmed);
        OptionLabel match = null;
        int matchCount = 0;
        for (int i = 0; i < OPTION_COUNT; i++) {
            String value = options.get(i);
            if (value.isBlank()) {
                continue;
            }
            if (normalizeOptionKey(value).equals(key)) {
                matchCount++;
                match = OPTION_LABELS[i];
            }
        }
        if (matchCount == 1) {
            return match;
        }
        if (matchCount > 1) {
            row.addError(FIELD_CORRECT_ANSWER,
                    FIELD_CORRECT_ANSWER + " is ambiguous: full answer text matches multiple options; use A, B, C, or D");
            return null;
        }
        return null;
    }

    private static String correctAnswerError(String raw) {
        return "Invalid correct answer '" + raw + "'; exactly one correct answer is required: "
                + "use A, B, C, D, 1-4, or the full text of exactly one option";
    }

    // ------------------------------------------------------------------
    // Image URL validation
    // ------------------------------------------------------------------

    private static String validateImageUrl(String field, String rawValue, RowAccumulator row) {
        if (rawValue == null || rawValue.isBlank()) {
            return null;
        }
        try {
            return QuestionService.normalizeMediaUrl(rawValue.trim());
        } catch (InvalidRequestException exception) {
            row.addError(field, field + ": " + exception.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------------
    // Source reading: CSV + XLSX
    // ------------------------------------------------------------------

    private static List<SourceRow> readSourceRows(byte[] content, String extension)
            throws IOException, CsvFormatException {
        if (extension.equals("xlsx")) {
            return readXlsxRows(content);
        }
        return readCsvRows(content);
    }

    private static List<SourceRow> readCsvRows(byte[] content) throws CharacterCodingException, CsvFormatException {
        String text = decodeUtf8(content);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        List<List<String>> table = parseCsv(text);
        List<SourceRow> rows = new ArrayList<>();
        for (int i = 0; i < table.size(); i++) {
            rows.add(new SourceRow(i + 1, rightTrimBlankCells(table.get(i))));
        }
        trimTrailingBlankRows(rows);
        return rows;
    }

    private static List<SourceRow> readXlsxRows(byte[] content) throws IOException {
        List<SourceRow> rows = new ArrayList<>();
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            if (workbook.getNumberOfSheets() == 0) {
                return List.of();
            }
            StringBuilder extraSheets = new StringBuilder();
            for (int s = 1; s < workbook.getNumberOfSheets(); s++) {
                Sheet other = workbook.getSheetAt(s);
                if (sheetHasAnyContent(other)) {
                    if (extraSheets.length() > 0) {
                        extraSheets.append(", ");
                    }
                    extraSheets.append(other.getSheetName());
                }
            }
            if (extraSheets.length() > 0) {
                throw new CsvFormatException(
                        "Data found on other sheet(s): " + extraSheets + "; only the first sheet is read");
            }
            Sheet sheet = workbook.getSheetAt(0);
            if (sheet == null) {
                return List.of();
            }
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            int lastRow = sheet.getLastRowNum();
            for (int r = 0; r <= lastRow; r++) {
                Row source = sheet.getRow(r);
                List<String> cells = new ArrayList<>();
                int lastCell = source == null ? -1 : source.getLastCellNum();
                for (int c = 0; c < lastCell; c++) {
                    Cell cell = source.getCell(c);
                    cells.add(cell == null ? "" : formatter.formatCellValue(cell));
                }
                rows.add(new SourceRow(r + 1, rightTrimBlankCells(cells)));
            }
            trimTrailingBlankRows(rows);
        } catch (CsvFormatException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new IOException("Unable to read XLSX content", exception);
        }
        return rows;
    }

    private static boolean sheetHasAnyContent(Sheet sheet) {
        if (sheet == null) {
            return false;
        }
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        int lastRow = sheet.getLastRowNum();
        for (int r = 0; r <= lastRow; r++) {
            Row row = sheet.getRow(r);
            if (row == null) {
                continue;
            }
            short lastCell = row.getLastCellNum();
            for (int c = 0; c < lastCell; c++) {
                Cell cell = row.getCell(c);
                if (cell == null) {
                    continue;
                }
                String value = formatter.formatCellValue(cell);
                if (!value.isBlank()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String decodeUtf8(byte[] content) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(content))
                .toString();
    }

    /** RFC-4180 style CSV reader with embedded-newline + escaped-quote support. */
    private static List<List<String>> parseCsv(String input) throws CsvFormatException {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        boolean afterClosingQuote = false;
        boolean fieldStarted = false;
        boolean recordStarted = false;
        int i = 0;
        int len = input.length();

        while (i < len) {
            char c = input.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < len && input.charAt(i + 1) == '"') {
                        field.append('"');
                        i += 2;
                    } else {
                        inQuotes = false;
                        afterClosingQuote = true;
                        i++;
                    }
                } else {
                    field.append(c);
                    i++;
                }
                continue;
            }

            if (afterClosingQuote) {
                if (c == ',') {
                    endCsvField(row, field);
                    fieldStarted = false;
                    afterClosingQuote = false;
                    i++;
                } else if (c == '\r' || c == '\n') {
                    endCsvField(row, field);
                    rows.add(row);
                    row = new ArrayList<>();
                    fieldStarted = false;
                    afterClosingQuote = false;
                    recordStarted = false;
                    if (c == '\r' && i + 1 < len && input.charAt(i + 1) == '\n') {
                        i += 2;
                    } else {
                        i++;
                    }
                } else if (Character.isWhitespace(c)) {
                    i++;
                } else {
                    throw new CsvFormatException("unexpected content after closing quote");
                }
                continue;
            }

            if (c == '"') {
                if (fieldStarted || field.length() > 0) {
                    throw new CsvFormatException("quote inside unquoted field");
                }
                inQuotes = true;
                fieldStarted = true;
                recordStarted = true;
                i++;
            } else if (c == ',') {
                endCsvField(row, field);
                fieldStarted = false;
                recordStarted = true;
                i++;
            } else if (c == '\r' || c == '\n') {
                endCsvField(row, field);
                rows.add(row);
                row = new ArrayList<>();
                fieldStarted = false;
                recordStarted = false;
                if (c == '\r' && i + 1 < len && input.charAt(i + 1) == '\n') {
                    i += 2;
                } else {
                    i++;
                }
            } else {
                field.append(c);
                fieldStarted = true;
                recordStarted = true;
                i++;
            }
        }

        if (inQuotes) {
            throw new CsvFormatException("unclosed quoted field");
        }
        if (afterClosingQuote || fieldStarted || field.length() > 0 || !row.isEmpty() || recordStarted) {
            endCsvField(row, field);
            rows.add(row);
        }
        return rows;
    }

    private static void endCsvField(List<String> row, StringBuilder field) {
        row.add(field.toString());
        field.setLength(0);
    }

    private static List<String> rightTrimBlankCells(List<String> cells) {
        List<String> copy = new ArrayList<>(cells);
        while (!copy.isEmpty() && copy.get(copy.size() - 1).isBlank()) {
            copy.remove(copy.size() - 1);
        }
        return copy;
    }

    private static void trimTrailingBlankRows(List<SourceRow> rows) {
        while (!rows.isEmpty() && rows.get(rows.size() - 1).cells().isEmpty()) {
            rows.remove(rows.size() - 1);
        }
        while (!rows.isEmpty()) {
            SourceRow last = rows.get(rows.size() - 1);
            if (last.cells().size() == 1 && last.cells().get(0).isBlank()) {
                rows.remove(rows.size() - 1);
            } else if (last.cells().isEmpty()) {
                rows.remove(rows.size() - 1);
            } else {
                break;
            }
        }
    }

    private static int lastNonBlankCellIndex(List<String> cells) {
        int last = -1;
        for (int i = 0; i < cells.size(); i++) {
            if (!cells.get(i).isBlank()) {
                last = i;
            }
        }
        return last;
    }

    private static String readCell(List<String> cells, int index) {
        if (index < 0 || index >= cells.size()) {
            return "";
        }
        String value = cells.get(index);
        return value == null ? "" : value;
    }

    // ------------------------------------------------------------------
    // Header canonicalization
    // ------------------------------------------------------------------

    private static Set<String> buildKnownHeaders() {
        Set<String> known = new HashSet<>(REQUIRED_HEADERS);
        known.addAll(OPTIONAL_HEADERS);
        return known;
    }

    private static String canonicalizeHeader(String raw, boolean firstColumn) {
        String value = raw == null ? "" : raw.trim();
        if (firstColumn && value.startsWith("\uFEFF")) {
            value = value.substring(1).trim();
        }
        return value.toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    // ------------------------------------------------------------------
    // Keys, messages, helpers
    // ------------------------------------------------------------------

    private static String normalizeQuestionKey(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static String normalizeOptionKey(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static CsvRowError error(Integer rowNumber, String field, String message) {
        return new CsvRowError(rowNumber, field, message);
    }

    private static String sha256Hex(byte[] content) {
        if (content == null) {
            throw new InvalidRequestException("File content must not be null");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to compute file hash", exception);
        }
    }

    /** Bind a preview token to the exact uploaded bytes for the Super Over import scope. */
    private static String superOverPreviewTokenBinding(byte[] content) {
        String contentHash = sha256Hex(content);
        String scope = contentHash + "|super-over|";
        return sha256Hex(scope.getBytes(StandardCharsets.UTF_8));
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null
                || actingAdmin.getStatus() != AdminUserStatus.ACTIVE
                || actingAdmin.getId() == null) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }

    // ------------------------------------------------------------------
    // Sample template (Super Over: no round, no difficulty/points columns)
    // ------------------------------------------------------------------

    public byte[] generateSampleTemplate() {
        String[] headers = {
                FIELD_QUESTION_TEXT,
                FIELD_OPTION_A, FIELD_OPTION_B, FIELD_OPTION_C, FIELD_OPTION_D,
                FIELD_CORRECT_ANSWER,
                FIELD_CONTENT_FORMAT,
                FIELD_EXPLANATION,
                FIELD_IMAGE_URL,
                FIELD_IMAGE_ALT_TEXT,
                FIELD_OPTION_A_IMAGE_URL,
                FIELD_OPTION_B_IMAGE_URL,
                FIELD_OPTION_C_IMAGE_URL,
                FIELD_OPTION_D_IMAGE_URL
        };

        String[][] samples = {
                {
                        "Which property says a(b + c) = ab + ac?", "Commutative", "Associative",
                        "Distributive", "Identity", "C", "PLAIN_TEXT",
                        "The distributive property.", "", "", "", "", "", ""
                },
                {
                        "Solve $x^2 - 5x + 6 = 0$.", "$x = 1, 6$", "$x = 2, 3$", "$x = -2, -3$",
                        "$x = 5, 6$", "B", "LATEX", "Factor: (x - 2)(x - 3) = 0.", "", "", "", "", "", ""
                },
                {
                        "What is 15% of 80?", "10", "12", "14", "16", "B", "PLAIN_TEXT",
                        "15% of 80 = 0.15 x 80 = 12.", "", "", "", "", "", ""
                },
                {
                        "If $f(x)=2x^2-3x+1$, find $f(-2)$.", "$15$", "$13$", "$11$", "$9$", "A", "LATEX",
                        "Substitute -2: 2(4) - 3(-2) + 1 = 4 + 6 + 1 = 11.", "", "", "", "", "", ""
                },
                {
                        "How many degrees are in a right angle?", "45", "90", "180", "360", "B", "PLAIN_TEXT",
                        "A right angle is 90 degrees.", "", "", "", "", "", ""
                }
        };

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Super Over Questions");
            Row header = sheet.createRow(0);
            for (int c = 0; c < headers.length; c++) {
                header.createCell(c).setCellValue(headers[c]);
            }
            for (int r = 0; r < samples.length; r++) {
                Row data = sheet.createRow(r + 1);
                for (int c = 0; c < samples[r].length; c++) {
                    data.createCell(c).setCellValue(samples[r][c]);
                }
            }
            for (int c = 0; c < headers.length; c++) {
                sheet.autoSizeColumn(c);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to generate Super Over sample template", exception);
        }
    }

    // ------------------------------------------------------------------
    // Internal types
    // ------------------------------------------------------------------

    private record SourceRow(int rowNumber, List<String> cells) {
    }

    private record PreparedQuestion(QuestionInput input, String explanation) {
    }

    private record SuperOverImportValidation(
            List<SuperOverQuestionImportRowView> rows,
            List<CsvRowError> errors,
            List<PreparedQuestion> prepared,
            boolean valid
    ) {
    }

    private static final class RowAccumulator {
        private final int rowNumber;
        private String questionText = "";
        private final List<String> options = new ArrayList<>(List.of("", "", "", ""));
        private String correctAnswerRaw = "";
        private OptionLabel correctAnswer;
        private String contentFormatRaw = "";
        private ContentFormat contentFormat;
        private String explanation;
        private String imageUrl;
        private String imageAltText;
        private final List<String> optionImageUrls = new ArrayList<>(List.of("", "", "", ""));
        private final List<CsvRowError> errors = new ArrayList<>();

        private RowAccumulator(int rowNumber) {
            this.rowNumber = rowNumber;
        }

        private int rowNumber() {
            return rowNumber;
        }

        private void addError(String field, String message) {
            errors.add(error(rowNumber, field, message));
        }
    }

    private static final class CsvFormatException extends RuntimeException {
        private CsvFormatException(String message) {
            super(message);
        }
    }

    // Field name constants used for file-level errors.
    private static final String FIELD_FILE = "file";
    private static final String FIELD_HEADER = "header";
    private static final String FIELD_ROW = "row";

    private static SuperOverImportValidation invalid(List<CsvRowError> errors) {
        return new SuperOverImportValidation(List.of(), errors, List.of(), false);
    }

    private static SuperOverImportValidation invalidWithErrors(List<CsvRowError> errors,
                                                               List<SuperOverQuestionImportRowView> rows) {
        return new SuperOverImportValidation(rows, errors, List.of(), false);
    }

    private static String extensionOf(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new InvalidRequestException("A .xlsx or .csv file is required");
        }
        String name = originalFilename.trim();
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            throw new InvalidRequestException("Only .xlsx or .csv files are supported");
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
