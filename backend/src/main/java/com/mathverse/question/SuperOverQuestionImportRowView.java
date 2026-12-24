package com.mathverse.question;

import com.mathverse.team.CsvRowError;

import java.util.List;

/**
 * One parsed source row from a Super Over question bulk import, returned in
 * preview. Invalid rows are returned (never silently skipped); {@code errors}
 * lists every validation failure for the row. Every row is scope
 * {@code SUPER_OVER}, difficulty {@code HARD}, points {@code 0}; imported
 * questions always start as {@code DRAFT}. There is no round column and no
 * MAIN scope in a Super Over import.
 */
public record SuperOverQuestionImportRowView(
        int rowNumber,
        String questionText,
        List<String> options,
        String correctAnswer,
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

    public SuperOverQuestionImportRowView {
        options = options == null ? List.of() : List.copyOf(options);
        optionImageUrls = optionImageUrls == null ? List.of() : List.copyOf(optionImageUrls);
        errors = errors == null ? List.of() : List.copyOf(errors);
    }
}
