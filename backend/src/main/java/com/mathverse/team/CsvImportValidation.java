package com.mathverse.team;

import java.util.List;

/**
 * Validation outcome for an uploaded team CSV batch: the parsed team records and
 * any row-level validation errors. A batch is valid only when at least one team
 * record was parsed and the error list is empty.
 */
public record CsvImportValidation(
        List<TeamImportRecord> records,
        List<CsvRowError> errors
) {

    public boolean isValid() {
        return records != null
                && !records.isEmpty()
                && (errors == null || errors.isEmpty());
    }

    public int rowCount() {
        return records == null ? 0 : records.size();
    }
}
