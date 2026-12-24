package com.mathverse.common;

import org.springframework.http.HttpStatus;

public class InvalidStateTransitionException extends IllegalStateException implements ApiProblem {

    public InvalidStateTransitionException(String message) {
        super(message);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.CONFLICT;
    }

    @Override
    public String code() {
        return "INVALID_STATE_TRANSITION";
    }

    @Override
    public String publicMessage() {
        return "The requested state transition is not allowed";
    }
}
