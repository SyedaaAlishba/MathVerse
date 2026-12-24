package com.mathverse.common;

import org.springframework.http.HttpStatus;

public class CompetitionNotAvailableException extends RuntimeException implements ApiProblem {

    public CompetitionNotAvailableException(String message) {
        super(message);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.NOT_FOUND;
    }

    @Override
    public String code() {
        return "COMPETITION_NOT_AVAILABLE";
    }

    @Override
    public String publicMessage() {
        return "This competition is no longer available. Please log in again.";
    }
}
