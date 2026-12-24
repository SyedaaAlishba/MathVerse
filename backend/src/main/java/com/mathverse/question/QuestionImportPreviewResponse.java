package com.mathverse.question;

import com.mathverse.team.CsvRowError;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Preview-and-confirm response for the competition-wide question import.
 * {@code rows} contains every data row in the uploaded file, valid or invalid;
 * {@code errors} contains file-level problems plus every per-row error.
 * {@code roundGroups} slices the same rows by round (ROUND_1..ROUND_4) so the
 * admin can preview the import grouped by round and difficulty before
 * confirming. Confirmation is available only when {@code valid} is true and
 * {@code token} is non-null.
 */
public record QuestionImportPreviewResponse(
        String fileHash,
        String token,
        Instant expiresAt,
        int rowCount,
        int validRowCount,
        int invalidRowCount,
        boolean valid,
        Map<String, Integer> difficultyCounts,
        List<RoundImportGroup> roundGroups,
        List<QuestionImportRowView> rows,
        List<CsvRowError> errors
) {
    public QuestionImportPreviewResponse {
        difficultyCounts = difficultyCounts == null ? Map.of() : Map.copyOf(difficultyCounts);
        roundGroups = roundGroups == null ? List.of() : List.copyOf(roundGroups);
        rows = rows == null ? List.of() : List.copyOf(rows);
        errors = errors == null ? List.of() : List.copyOf(errors);
    }
}
