package com.mathverse.common;

import org.springframework.http.HttpStatus;

/**
 * Expected failure when a caller exceeds an applied rate limit. The public
 * message is fixed; no caller identity, credential, or attempt details are
 * echoed.
 */
public class RateLimitExceededException extends RuntimeException implements ApiProblem {

    public RateLimitExceededException(String message) {
        super(message);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.TOO_MANY_REQUESTS;
    }

    @Override
    public String code() {
        return "RATE_LIMIT_EXCEEDED";
    }

    @Override
    public String publicMessage() {
        return "Rate limit exceeded";
    }
}
