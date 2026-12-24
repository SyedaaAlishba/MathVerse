package com.mathverse.team;

/**
 * Row-specific validation error for a rejected CSV batch.
 *
 * <p>{@code rowNumber} is null for file-level errors, 1 for header errors, and the
 * actual physical CSV line number for data-row errors.
 */
public record CsvRowError(
        Integer rowNumber,
        String field,
        String message
) {
}
