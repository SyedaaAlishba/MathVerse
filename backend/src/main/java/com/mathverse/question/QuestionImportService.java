package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.round.Round;
import com.mathverse.round.RoundRepository;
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
 * Competition-wide bulk question import from a single CSV/Excel file.
 *
 * <p>Admin uploads ONE file containing all 36 main questions. Each row carries
 * a {@code round} column ({@code ROUND_1}..{@code ROUND_4}) so questions are
 * grouped and validated by round automatically: exactly 9 questions per round
 * (3 EASY + 3 MEDIUM + 3 HARD). Nothing in the file is silently skipped;
 * invalid rows are reported with row number + reason and confirmation is
 * rejected unless every row is valid and every round is complete.
 *
 * <p>Preview-and-confirm workflow: upload → preview (grouped by round and
 * difficulty, with clear errors) → confirm. Confirmed questions are created as
 * {@link QuestionStatus#DRAFT}, each assigned to its round via
 * {@link QuestionService#createQuestion(QuestionInput, AdminUser)}; no round or
 * competition state is changed and nothing is published or started. Admin
 * verifies each question and marks it {@link QuestionStatus#READY} manually
 * before a round can start.
 */
@Service
public class QuestionImportService {

    public static final int MAX_FILE_SIZE_BYTES = 5 * 1024 * 1024;
    public static final int QUESTIONS_PER_ROUND = 9;
    public static final int TOTAL_QUESTIONS = 36;
    public static final int MAX_PER_DIFFICULTY = 3;   // 3 EASY + 3 MEDIUM + 3 HARD per round
    public static final int ROUND_COUNT = 4;
    public static final int OPTION_COUNT = 4;
    public static final int MAX_IMAGE_ALT_TEXT_LENGTH = 500;
    public static final String TEMPLATE_FILENAME = "mathverse-question-import-template.xlsx";
    public static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private static final OptionLabel[] OPTION_LABELS = OptionLabel.values();   // A, B, C, D

    private static final Map<QuestionDifficulty, Integer> POINTS_BY_DIFFICULTY = Map.of(
            QuestionDifficulty.EASY, 100,
            QuestionDifficulty.MEDIUM, 150,
            QuestionDifficulty.HARD, 200
    );

    /** Round labels accepted in the {@code round} column, case-insensitive. */
    private static final Map<String, Integer> ROUND_BY_LABEL = new HashMap<>();
    static {
        ROUND_BY_LABEL.put("ROUND_1", 1);
        ROUND_BY_LABEL.put("ROUND_2", 2);
        ROUND_BY_LABEL.put("ROUND_3", 3);
        ROUND_BY_LABEL.put("ROUND_4", 4);
    }

    private static final String FIELD_FILE = "file";
    private static final String FIELD_HEADER = "header";
    private static final String FIELD_ROW = "row";
    private static final String FIELD_ROUND = "round";
    private static final String FIELD_QUESTION_TEXT = "question_text";
    private static final String FIELD_OPTION_A = "option_a";
    private static final String FIELD_OPTION_B = "option_b";
    private static final String FIELD_OPTION_C = "option_c";
    private static final String FIELD_OPTION_D = "option_d";
    private static final String FIELD_CORRECT_ANSWER = "correct_answer";
    private static final String FIELD_DIFFICULTY = "difficulty";
    private static final String FIELD_CONTENT_FORMAT = "content_format";
    private static final String FIELD_EXPLANATION = "explanation";
    private static final String FIELD_IMAGE_URL = "image_url";
    private static final String FIELD_IMAGE_ALT_TEXT = "image_alt_text";
    private static final String FIELD_OPTION_A_IMAGE_URL = "option_a_image_url";
    private static final String FIELD_OPTION_B_IMAGE_URL = "option_b_image_url";
    private static final String FIELD_OPTION_C_IMAGE_URL = "option_c_image_url";
    private static final String FIELD_OPTION_D_IMAGE_URL = "option_d_image_url";
    private static final String FIELD_DUPLICATE = "duplicate";

    private static final List<String> REQUIRED_HEADERS = List.of(
            FIELD_ROUND,
            FIELD_QUESTION_TEXT,
            FIELD_OPTION_A,
            FIELD_OPTION_B,
            FIELD_OPTION_C,
            FIELD_OPTION_D,
            FIELD_CORRECT_ANSWER,
            FIELD_DIFFICULTY,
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
            FIELD_OPTION_A, FIELD_OPTION_B, FIELD_OPTION_C, FIELD_OPTION_D);

    private static final Set<String> KNOWN_HEADERS = buildKnownHeaders();

    private final QuestionRepository questionRepository;
    private final RoundRepository roundRepository;
    private final QuestionService questionService;
    private final CsvPreviewTokenService previewTokenService;

    @Autowired
    public QuestionImportService(
            QuestionRepository questionRepository,
            RoundRepository roundRepository,
            QuestionService questionService,
            CsvPreviewTokenService previewTokenService
    ) {
        this.questionRepository = Objects.requireNonNull(questionRepository, "questionRepository must not be null");
        this.roundRepository = Objects.requireNonNull(roundRepository, "roundRepository must not be null");
        this.questionService = Objects.requireNonNull(questionService, "questionService must not be null");
        this.previewTokenService = Objects.requireNonNull(previewTokenService, "previewTokenService must not be null");
    }

    // ------------------------------------------------------------------
    // Preview (competition-wide)
    // ------------------------------------------------------------------

    @Transactional
    public QuestionImportPreviewResponse previewCompetitionImport(
            UUID competitionId,
            byte[] content,
            String originalFilename,
            AdminUser actingAdmin
    ) {
        requireActiveAdmin(actingAdmin);
        requireCompetitionId(competitionId);

        // Any new preview attempt supersedes earlier previews for this admin
        // and competition, even if the new file does not produce a token.
        previewTokenService.invalidateActivePreviewTokens(
                PreviewTokenScope.QUESTION_IMPORT, competitionId, actingAdmin.getId());

        byte[] safeContent = content == null ? new byte[0] : content;
        QuestionImportValidation validation = validateCompetition(competitionId, safeContent, originalFilename);

        String fileHash = sha256Hex(safeContent);
        String token = null;
        Instant expiresAt = null;
        if (validation.valid()) {
            CsvPreviewToken previewToken = previewTokenService.issuePreviewToken(
                    PreviewTokenScope.QUESTION_IMPORT,
                    competitionId,
                    actingAdmin.getId(),
                    competitionPreviewTokenBinding(competitionId, safeContent));
            token = previewToken.token();
            expiresAt = previewToken.expiresAt();
        }

        int validRows = (int) validation.rows().stream().filter(QuestionImportRowView::valid).count();
        return new QuestionImportPreviewResponse(
                fileHash,
                token,
                expiresAt,
                validation.rows().size(),
                validRows,
                validation.rows().size() - validRows,
                validation.valid(),
                difficultyCounts(validation.rows()),
                roundGroups(validation.rows()),
                validation.rows(),
                validation.errors()
        );
    }

    // ------------------------------------------------------------------
    // Confirm (competition-wide)
    // ------------------------------------------------------------------

    @Transactional
    public QuestionImportConfirmResponse confirmCompetitionImport(
            UUID competitionId,
            byte[] content,
            String originalFilename,
            String token,
            AdminUser actingAdmin
    ) {
        requireActiveAdmin(actingAdmin);
        requireCompetitionId(competitionId);

        byte[] safeContent = content == null ? new byte[0] : content;
        // Validate + consume the exact persisted preview for this admin and
        // competition before touching rounds or importing anything. The token
        // is never regenerated or silently replaced on confirmation.
        previewTokenService.consumePreviewToken(
                PreviewTokenScope.QUESTION_IMPORT,
                competitionId,
                actingAdmin.getId(),
                token,
                competitionPreviewTokenBinding(competitionId, safeContent));

        // Serialize concurrent imports into the same competition; the per-round
        // completeness checks then see committed questions. No round or
        // competition state is modified and nothing is published or started.
        roundRepository.acquireRoundWriteLock();

        // Re-resolve and pessimistically lock every target round so the import
        // observes a stable set of rounds while questions are created.
        Map<Integer, Round> roundsByNumber = resolveRounds(competitionId);
        for (int n = 1; n <= ROUND_COUNT; n++) {
            Round round = roundsByNumber.get(n);
            if (round == null || roundRepository.findByIdForUpdate(round.getId()).isEmpty()) {
                throw new ResourceNotFoundException("Round " + n + " not found in competition " + competitionId);
            }
        }

        QuestionImportValidation validation = validateCompetition(competitionId, safeContent, originalFilename);
        if (!validation.valid()) {
            throw new CsvValidationException(validation.errors());
        }

        int imported = 0;
        Map<Integer, Integer> importedByRound = new HashMap<>();
        List<UUID> createdQuestionIds = new ArrayList<>();
        for (PreparedQuestion prepared : validation.prepared()) {
            Question created = questionService.createQuestion(prepared.input(), actingAdmin);
            created.setExplanation(prepared.explanation());
            questionRepository.save(created);
            createdQuestionIds.add(created.getId());
            importedByRound.merge(prepared.roundNumber(), 1, Integer::sum);
            imported++;
        }
        return new QuestionImportConfirmResponse(true, imported, validation.rows().size(),
                createdQuestionIds, importedByRound);
    }

    // ------------------------------------------------------------------
    // Validation pipeline (competition-wide)
    // ------------------------------------------------------------------

    private QuestionImportValidation validateCompetition(UUID competitionId, byte[] content,
                                                         String originalFilename) {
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

        // ---- Target rounds for this competition ---------------------------
        Map<Integer, Round> roundsByNumber = resolveRounds(competitionId);

        // ---- Existing non-archived MAIN questions per target round ---------
        Map<Integer, Set<String>> existingQuestionKeys = new HashMap<>();
        for (Map.Entry<Integer, Round> entry : roundsByNumber.entrySet()) {
            List<Question> existingQuestions = questionRepository.findByRoundId(entry.getValue().getId());
            if (existingQuestions == null) {
                existingQuestions = List.of();
            }
            Set<String> keys = new HashSet<>();
            for (Question question : existingQuestions) {
                if (question == null
                        || question.getQuestionScope() != QuestionScope.MAIN
                        || question.getStatus() == QuestionStatus.ARCHIVED) {
                    continue;
                }
                String key = normalizeQuestionKey(question.getQuestionText());
                if (!key.isBlank()) {
                    keys.add(key);
                }
            }
            existingQuestionKeys.put(entry.getKey(), keys);
        }

        // ---- Per-row validation --------------------------------------------
        int nCols = rawHeader.size();
        List<RowAccumulator> accumulators = new ArrayList<>();
        for (SourceRow source : dataRows) {
            accumulators.add(validateRow(source, columnIndex, nCols, headerValid, roundsByNumber));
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

        // Duplicate detection against existing questions in the same target round
        for (RowAccumulator row : accumulators) {
            if (row.roundNumber == null) {
                continue;
            }
            String key = normalizeQuestionKey(row.questionText);
            if (key.isBlank()) {
                continue;
            }
            Set<String> existingKeys = existingQuestionKeys.get(row.roundNumber);
            if (existingKeys != null && existingKeys.contains(key)) {
                row.addError(FIELD_DUPLICATE, "Duplicate question: this question already exists in " + row.round);
            }
        }

        // ---- Build output + prepared questions -----------------------------
        List<CsvRowError> allErrors = new ArrayList<>(fileErrors);
        List<QuestionImportRowView> rows = new ArrayList<>();
        List<PreparedQuestion> prepared = new ArrayList<>();
        ContentFormat safeContentFormat = ContentFormat.PLAIN_TEXT;

        for (RowAccumulator row : accumulators) {
            for (CsvRowError rowError : row.errors) {
                allErrors.add(error(row.rowNumber, rowError.field(), rowError.message()));
            }
            boolean valid = row.errors.isEmpty();
            ContentFormat contentFormat = row.contentFormat == null ? safeContentFormat : row.contentFormat;
            Integer points = row.difficulty == null ? null : POINTS_BY_DIFFICULTY.get(row.difficulty);
            String correctAnswer = row.correctAnswer == null ? row.correctAnswerRaw : row.correctAnswer.name();
            rows.add(new QuestionImportRowView(
                    row.rowNumber,
                    row.roundNumber,
                    row.round == null ? row.roundRaw : row.round,
                    row.questionText,
                    List.copyOf(row.options),
                    correctAnswer == null ? "" : correctAnswer,
                    row.difficulty == null ? row.difficultyRaw : row.difficulty.name(),
                    row.contentFormat == null ? row.contentFormatRaw : row.contentFormat.name(),
                    row.explanation == null ? "" : row.explanation,
                    row.imageUrl == null ? "" : row.imageUrl,
                    row.imageAltText == null ? "" : row.imageAltText,
                    List.copyOf(row.optionImageUrls),
                    points,
                    QuestionImportRowView.STATUS_DRAFT,
                    valid,
                    List.copyOf(row.errors)
            ));
            if (valid && row.roundNumber != null) {
                Round round = roundsByNumber.get(row.roundNumber);
                prepared.add(toPreparedQuestion(round.getId(), row, contentFormat, row.roundNumber));
            }
        }

        // Round completeness: exactly 9 valid questions per round,
        // 3 EASY + 3 MEDIUM + 3 HARD (file must contain exactly 36 total).
        Map<Integer, Integer> validByRound = new HashMap<>();
        Map<Integer, Map<QuestionDifficulty, Integer>> validDifficultyByRound = new HashMap<>();
        for (RowAccumulator row : accumulators) {
            if (!row.errors.isEmpty() || row.roundNumber == null || row.difficulty == null) {
                continue;
            }
            validByRound.merge(row.roundNumber, 1, Integer::sum);
            validDifficultyByRound.computeIfAbsent(row.roundNumber, k -> new EnumMap<>(QuestionDifficulty.class))
                    .merge(row.difficulty, 1, Integer::sum);
        }
        for (int n = 1; n <= ROUND_COUNT; n++) {
            int total = validByRound.getOrDefault(n, 0);
            Map<QuestionDifficulty, Integer> byDiff = validDifficultyByRound.getOrDefault(n, Map.of());
            int easy = byDiff.getOrDefault(QuestionDifficulty.EASY, 0);
            int medium = byDiff.getOrDefault(QuestionDifficulty.MEDIUM, 0);
            int hard = byDiff.getOrDefault(QuestionDifficulty.HARD, 0);
            if (total != QUESTIONS_PER_ROUND || easy != MAX_PER_DIFFICULTY
                    || medium != MAX_PER_DIFFICULTY || hard != MAX_PER_DIFFICULTY) {
                allErrors.add(error(null, FIELD_ROUND, roundCompletenessMessage(n, total, easy, medium, hard)));
            }
        }
        if (accumulators.size() != TOTAL_QUESTIONS) {
            allErrors.add(error(null, FIELD_FILE,
                    "File must contain exactly " + TOTAL_QUESTIONS + " questions (" + QUESTIONS_PER_ROUND
                            + " per round x " + ROUND_COUNT + " rounds: 3 EASY + 3 MEDIUM + 3 HARD each), "
                            + "found " + accumulators.size()));
        }

        boolean valid = allErrors.isEmpty() && prepared.size() == TOTAL_QUESTIONS && !accumulators.isEmpty()
                && roundGroupsComplete(validByRound, validDifficultyByRound);
        return new QuestionImportValidation(rows, allErrors, prepared, valid);
    }

    private Map<Integer, Round> resolveRounds(UUID competitionId) {
        Map<Integer, Round> rounds = new HashMap<>();
        for (int n = 1; n <= ROUND_COUNT; n++) {
            final int roundNumber = n;
            roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) roundNumber)
                    .ifPresent(round -> rounds.put(roundNumber, round));
        }
        return rounds;
    }

    private static boolean roundGroupsComplete(Map<Integer, Integer> validByRound,
                                               Map<Integer, Map<QuestionDifficulty, Integer>> validDifficultyByRound) {
        for (int n = 1; n <= ROUND_COUNT; n++) {
            int total = validByRound.getOrDefault(n, 0);
            Map<QuestionDifficulty, Integer> byDiff = validDifficultyByRound.getOrDefault(n, Map.of());
            if (total != QUESTIONS_PER_ROUND
                    || byDiff.getOrDefault(QuestionDifficulty.EASY, 0) != MAX_PER_DIFFICULTY
                    || byDiff.getOrDefault(QuestionDifficulty.MEDIUM, 0) != MAX_PER_DIFFICULTY
                    || byDiff.getOrDefault(QuestionDifficulty.HARD, 0) != MAX_PER_DIFFICULTY) {
                return false;
            }
        }
        return true;
    }

    private static String roundCompletenessMessage(int roundNumber, int total, int easy, int medium, int hard) {
        return "Round ROUND_" + roundNumber + ": expected " + QUESTIONS_PER_ROUND + " valid questions "
                + "(3 EASY + 3 MEDIUM + 3 HARD), found " + total + " (" + easy + " EASY + " + medium
                + " MEDIUM + " + hard + " HARD)";
    }

    // ------------------------------------------------------------------
    // Per-row validation
    // ------------------------------------------------------------------

    private RowAccumulator validateRow(
            SourceRow source,
            Map<String, Integer> columnIndex,
            int nCols,
            boolean headerValid,
            Map<Integer, Round> roundsByNumber
    ) {
        int rowNumber = source.rowNumber();
        RowAccumulator row = new RowAccumulator(rowNumber);
        List<String> cells = source.cells() == null ? List.of() : source.cells();

        // Extra cells: nothing in the file is silently skipped.
        int lastNonBlank = lastNonBlankCellIndex(cells);
        if (lastNonBlank >= nCols) {
            row.addError(FIELD_ROW, "Row has extra value in column " + (lastNonBlank + 1)
                    + "; header only has " + nCols + " column(s); extra data would not match any column");
        }

        boolean rowBlank = lastNonBlank < 0;

        // Round (required, competition-wide import)
        String roundRaw = readCell(cells, columnIndex.getOrDefault(FIELD_ROUND, -1)).trim();
        row.roundRaw = roundRaw;
        if (headerValid) {
            if (roundRaw.isBlank()) {
                row.addError(FIELD_ROUND, FIELD_ROUND + " is required");
            } else {
                String upper = roundRaw.toUpperCase(Locale.ROOT);
                Integer roundNumber = ROUND_BY_LABEL.get(upper);
                if (roundNumber == null) {
                    row.addError(FIELD_ROUND, "Invalid round '" + roundRaw
                            + "'; expected ROUND_1, ROUND_2, ROUND_3, or ROUND_4");
                } else {
                    row.round = "ROUND_" + roundNumber;
                    row.roundNumber = roundNumber;
                    if (!roundsByNumber.containsKey(roundNumber)) {
                        row.addError(FIELD_ROUND, "Round " + roundNumber
                                + " is not part of this competition; competition must include rounds ROUND_1 to ROUND_4");
                    }
                }
            }
        }

        // Read fields (only meaningful when header mapped correctly; still
        // populate outputs for preview).
        String questionText = readCell(cells, columnIndex.getOrDefault(FIELD_QUESTION_TEXT, -1)).trim();
        row.questionText = questionText;

        for (int i = 0; i < OPTION_COUNT; i++) {
            String value = readCell(cells, columnIndex.getOrDefault(OPTION_HEADERS.get(i), -1));
            row.options.set(i, value.trim());
        }

        String correctRaw = readCell(cells, columnIndex.getOrDefault(FIELD_CORRECT_ANSWER, -1)).trim();
        row.correctAnswerRaw = correctRaw;
        String difficultyRaw = readCell(cells, columnIndex.getOrDefault(FIELD_DIFFICULTY, -1)).trim();
        row.difficultyRaw = difficultyRaw;
        String contentRaw = readCell(cells, columnIndex.getOrDefault(FIELD_CONTENT_FORMAT, -1)).trim();
        row.contentFormatRaw = contentRaw;

        String explanationRaw = readCell(cells, columnIndex.getOrDefault(FIELD_EXPLANATION, -1)).trim();
        row.explanation = explanationRaw.isBlank() ? null : explanationRaw;

        // Image URL (question level)
        String imageUrlRaw = readCell(cells, columnIndex.getOrDefault(FIELD_IMAGE_URL, -1)).trim();
        row.imageUrl = validateImageUrl(FIELD_IMAGE_URL, imageUrlRaw, row);

        String imageAltRaw = readCell(cells, columnIndex.getOrDefault(FIELD_IMAGE_ALT_TEXT, -1)).trim();
        if (!imageAltRaw.isBlank()) {
            if (imageAltRaw.codePointCount(0, imageAltRaw.length()) > MAX_IMAGE_ALT_TEXT_LENGTH) {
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

            // Difficulty
            if (difficultyRaw.isBlank()) {
                row.addError(FIELD_DIFFICULTY, FIELD_DIFFICULTY + " is required");
            } else {
                String normalized = difficultyRaw.toUpperCase(Locale.ROOT);
                try {
                    row.difficulty = QuestionDifficulty.valueOf(normalized);
                } catch (IllegalArgumentException exception) {
                    row.addError(FIELD_DIFFICULTY, "Invalid difficulty '" + difficultyRaw
                            + "'; expected EASY, MEDIUM, or HARD");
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

        if (rowBlank) {
            // A blank physical row inside the file is invalid, not skipped;
            // required-field checks above already flag it. Nothing to add.
        }

        return row;
    }

    private PreparedQuestion toPreparedQuestion(UUID roundId, RowAccumulator row, ContentFormat contentFormat,
                                                int roundNumber) {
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
        QuestionDifficulty difficulty = row.difficulty == null ? QuestionDifficulty.EASY : row.difficulty;
        QuestionInput input = new QuestionInput(
                roundId,
                QuestionScope.MAIN,
                row.questionText.trim(),
                contentFormat,
                row.imageUrl,
                row.imageAltText,
                difficulty,
                POINTS_BY_DIFFICULTY.get(difficulty),
                options
        );
        return new PreparedQuestion(input, row.explanation, roundNumber);
    }

    // ------------------------------------------------------------------
    // Correct answer resolution
    // ------------------------------------------------------------------

    private static OptionLabel resolveCorrectAnswer(String raw, List<String> options, RowAccumulator row) {
        String trimmed = raw.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);

        // Letter form: A-D
        for (OptionLabel label : OPTION_LABELS) {
            if (label.name().equals(upper)) {
                return label;
            }
        }
        // Number form: 1-4
        if (upper.length() == 1 && upper.charAt(0) >= '1' && upper.charAt(0) <= '4') {
            return OPTION_LABELS[upper.charAt(0) - '1'];
        }
        // Full option text form: exactly one option matching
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
            // Reject data sitting on other sheets instead of silently skipping it.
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
        // A single empty cell on an otherwise blank line counts as blank row.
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

    // Blank lines in the middle of a file are kept (and rejected per-row);
    // only trailing blank rows are trimmed.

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
    // Round grouping for preview
    // ------------------------------------------------------------------

    private static List<RoundImportGroup> roundGroups(List<QuestionImportRowView> rows) {
        List<RoundImportGroup> groups = new ArrayList<>();
        for (int n = 1; n <= ROUND_COUNT; n++) {
            String round = "ROUND_" + n;
            List<QuestionImportRowView> roundRows = new ArrayList<>();
            int easy = 0, medium = 0, hard = 0;
            for (QuestionImportRowView row : rows) {
                if (row.roundNumber() != null && row.roundNumber() == n) {
                    roundRows.add(row);
                    if (row.valid()) {
                        switch (row.difficulty()) {
                            case "EASY" -> easy++;
                            case "MEDIUM" -> medium++;
                            case "HARD" -> hard++;
                        }
                    }
                }
            }
            int validRowCount = (int) roundRows.stream().filter(QuestionImportRowView::valid).count();
            groups.add(new RoundImportGroup(
                    n, round, roundRows.size(), validRowCount, roundRows.size() - validRowCount,
                    easy, medium, hard, List.copyOf(roundRows)
            ));
        }
        return groups;
    }

    private static Map<String, Integer> difficultyCounts(List<QuestionImportRowView> rows) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put(QuestionDifficulty.EASY.name(), 0);
        counts.put(QuestionDifficulty.MEDIUM.name(), 0);
        counts.put(QuestionDifficulty.HARD.name(), 0);
        for (QuestionImportRowView row : rows) {
            if (!row.valid() || row.difficulty() == null) {
                continue;
            }
            try {
                QuestionDifficulty difficulty = QuestionDifficulty.valueOf(row.difficulty());
                counts.merge(difficulty.name(), 1, Integer::sum);
            } catch (IllegalArgumentException ignored) {
                // invalid difficulty rows are reported per-row
            }
        }
        return counts;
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

    private static QuestionImportValidation invalid(List<CsvRowError> errors) {
        return new QuestionImportValidation(List.of(), errors, List.of(), false);
    }

    private static QuestionImportValidation invalidWithErrors(List<CsvRowError> errors,
                                                              List<QuestionImportRowView> rows) {
        return new QuestionImportValidation(rows, errors, List.of(), false);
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

    private static void requireCompetitionId(UUID competitionId) {
        if (competitionId == null) {
            throw new InvalidRequestException("competitionId is required");
        }
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null
                || actingAdmin.getStatus() != AdminUserStatus.ACTIVE
                || actingAdmin.getId() == null) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }

    /**
     * Bind a preview token to both the exact uploaded bytes and the target
     * competition. Reusing a valid preview for another competition must never
     * move imports into that competition.
     */
    private static String competitionPreviewTokenBinding(UUID competitionId, byte[] content) {
        String contentHash = sha256Hex(content);
        String scope = contentHash + "|competition|" + competitionId;
        return sha256Hex(scope.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(byte[] content) {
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

    // ------------------------------------------------------------------
    // Sample template (includes the round column)
    // ------------------------------------------------------------------

    public byte[] generateSampleTemplate() {
        String[] headers = {
                FIELD_ROUND,
                FIELD_QUESTION_TEXT,
                FIELD_OPTION_A, FIELD_OPTION_B, FIELD_OPTION_C, FIELD_OPTION_D,
                FIELD_CORRECT_ANSWER,
                FIELD_DIFFICULTY,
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
                        "ROUND_1", "What is $2 + 2$?", "3", "4", "5", "6", "B", "EASY", "LATEX",
                        "Two plus two equals four.", "", "", "", "", "", ""
                },
                {
                        "ROUND_2", "Which property says a(b + c) = ab + ac?", "Commutative", "Associative",
                        "Distributive", "Identity", "C", "MEDIUM", "PLAIN_TEXT", "The distributive property.",
                        "", "", "", "", "", ""
                },
                {
                        "ROUND_3", "Solve $x^2 - 5x + 6 = 0$.", "$x = 1, 6$", "$x = 2, 3$", "$x = -2, -3$",
                        "$x = 5, 6$", "B", "HARD", "LATEX", "Factor: (x - 2)(x - 3) = 0.", "", "", "", "", "", ""
                },
                {
                        "ROUND_4", "What is 15% of 80?", "10", "12", "14", "16", "B", "EASY", "PLAIN_TEXT",
                        "15% of 80 = 0.15 x 80 = 12.", "", "", "", "", "", ""
                }
        };

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Questions");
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
            throw new IllegalStateException("Unable to generate sample template", exception);
        }
    }

    // ------------------------------------------------------------------
    // Internal types
    // ------------------------------------------------------------------

    private record SourceRow(int rowNumber, List<String> cells) {
    }

    private record PreparedQuestion(QuestionInput input, String explanation, int roundNumber) {
    }

    private record QuestionImportValidation(
            List<QuestionImportRowView> rows,
            List<CsvRowError> errors,
            List<PreparedQuestion> prepared,
            boolean valid
    ) {
    }

    private static final class RowAccumulator {
        private final int rowNumber;
        private Integer roundNumber;
        private String round;
        private String roundRaw = "";
        private String questionText = "";
        private final List<String> options = new ArrayList<>(List.of("", "", "", ""));
        private String correctAnswerRaw = "";
        private OptionLabel correctAnswer;
        private String difficultyRaw = "";
        private QuestionDifficulty difficulty;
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

        private void addError(String field, String message) {
            errors.add(error(rowNumber, field, message));
        }
    }

    private static final class CsvFormatException extends RuntimeException {
        private CsvFormatException(String message) {
            super(message);
        }
    }
}
