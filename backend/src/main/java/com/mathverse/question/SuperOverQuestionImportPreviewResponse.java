package com.mathverse.question;

import com.mathverse.team.CsvRowError;

import java.time.Instant;
import java.util.List;

/**
 * Preview response for a Super Over question bulk import. {@code rows} contains
 * every data row in the uploaded file, valid or invalid; {@code errors}
 * contains file-level problems plus every per-row error. Confirmation is
 * available only when {@code valid} is true and {@code token} is non-null.
 * Exactly five valid rows are required; all rows must be HARD zero-point
 * SUPER_OVER questions.
 */
public record SuperOverQuestionImportPreviewResponse(
        String fileHash,
        String token,
        Instant expiresAt,
        int rowCount,
        int validRowCount,
        int invalidRowCount,
        boolean valid,
        List<SuperOverQuestionImportRowView> rows,
        List<CsvRowError> errors
) {
    public SuperOverQuestionImportPreviewResponse {
        rows = rows == null ? List.of() : List.copyOf(rows);
        errors = errors == null ? List.of() : List.copyOf(errors);
    }
}
