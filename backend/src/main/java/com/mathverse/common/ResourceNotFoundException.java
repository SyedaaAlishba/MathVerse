package com.mathverse.common;

import org.springframework.http.HttpStatus;

public class ResourceNotFoundException extends IllegalArgumentException implements ApiProblem {

    public ResourceNotFoundException(String message) {
        super(message);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.NOT_FOUND;
    }

    @Override
    public String code() {
        return "NOT_FOUND";
    }

    @Override
    public String publicMessage() {
        return "Resource not found";
    }
}
