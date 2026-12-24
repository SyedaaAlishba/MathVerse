package com.mathverse.common;

import org.springframework.http.HttpStatus;

/** Expected temporary service failure rendered with the shared ApiError body. */
public final class ServiceUnavailableException extends RuntimeException implements ApiProblem {

    public ServiceUnavailableException() {
        super("Service unavailable");
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.SERVICE_UNAVAILABLE;
    }

    @Override
    public String code() {
        return "SERVICE_UNAVAILABLE";
    }

    @Override
    public String publicMessage() {
        return "Service unavailable";
    }
}
