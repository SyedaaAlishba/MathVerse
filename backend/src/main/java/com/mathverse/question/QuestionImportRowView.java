package com.mathverse.question;

import com.mathverse.team.CsvRowError;

import java.util.List;

/**
 * One parsed source row from a bulk question import, returned in preview.
 * Invalid rows are returned (never silently skipped); {@code errors} lists every
 * validation failure for the row. {@code points} is auto-assigned from
 * {@code difficulty} when the difficulty is valid. Imported questions always
 * start as {@code DRAFT}. {@code round} is the {@code ROUND_1}..{@code ROUND_4}
 * value from the file; {@code roundNumber} is its 1..4 equivalent (null when
 * the round column is invalid and the row cannot be assigned to any round).
 */
public record QuestionImportRowView(
        int rowNumber,
        Integer roundNumber,
        String round,
        String questionText,
        List<String> options,
        String correctAnswer,
        String difficulty,
        String contentFormat,
        String explanation,
        String imageUrl,
        String imageAltText,
        List<String> optionImageUrls,
        Integer points,
        String status,
        boolean valid,
        List<CsvRowError> errors
) {
    public static final String STATUS_DRAFT = "DRAFT";

    public QuestionImportRowView {
        options = options == null ? List.of() : List.copyOf(options);
        optionImageUrls = optionImageUrls == null ? List.of() : List.copyOf(optionImageUrls);
        errors = errors == null ? List.of() : List.copyOf(errors);
    }
}
