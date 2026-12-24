package com.mathverse.common;

import org.springframework.http.HttpStatus;

/**
 * Invalid client input that is not a CSV validation result (for example a null
 * status value or an invalid filter).
 */
public class InvalidRequestException extends IllegalArgumentException implements ApiProblem {

    public InvalidRequestException(String message) {
        super(message);
    }

    public InvalidRequestException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.BAD_REQUEST;
    }

    @Override
    public String code() {
        return "INVALID_REQUEST";
    }

    @Override
    public String publicMessage() {
        return getMessage();
    }
}
