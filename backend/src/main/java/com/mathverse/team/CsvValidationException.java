package com.mathverse.team;

import java.util.List;

/**
 * Thrown when a CSV batch fails validation during preview or confirmation.
 */
public class CsvValidationException extends RuntimeException {

    private final List<CsvRowError> errors;

    public CsvValidationException(List<CsvRowError> errors) {
        super("CSV validation failed");
        this.errors = errors;
    }

    public List<CsvRowError> getErrors() {
        return errors;
    }
}
