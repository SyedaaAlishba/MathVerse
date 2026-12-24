package com.mathverse.common;

import org.springframework.http.HttpStatus;

public class ConflictException extends IllegalArgumentException implements ApiProblem {

    public ConflictException(String message) {
        super(message);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.CONFLICT;
    }

    @Override
    public String code() {
        return "CONFLICT";
    }

    @Override
    public String publicMessage() {
        return "The request conflicts with existing data";
    }
}
