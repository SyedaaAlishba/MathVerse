package com.mathverse.common;

import org.springframework.http.HttpStatus;

public class ForbiddenOperationException extends SecurityException implements ApiProblem {

    public ForbiddenOperationException(String message) {
        super(message);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.FORBIDDEN;
    }

    @Override
    public String code() {
        return "FORBIDDEN_OPERATION";
    }

    @Override
    public String publicMessage() {
        return "Access denied";
    }
}
