package com.mathverse.common;

import org.springframework.http.HttpStatus;

public class AuthenticationRequiredException extends SecurityException implements ApiProblem {

    public AuthenticationRequiredException(String message) {
        super(message);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.UNAUTHORIZED;
    }

    @Override
    public String code() {
        return "AUTHENTICATION_REQUIRED";
    }

    @Override
    public String publicMessage() {
        return "Authentication required";
    }
}
