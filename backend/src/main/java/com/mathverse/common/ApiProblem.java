package com.mathverse.common;

import org.springframework.http.HttpStatus;

/**
 * Explicit, expected API failure. Implementations must expose a stable public
 * message that never contains SQL, credentials, tokens, or internal details.
 */
public interface ApiProblem {

    HttpStatus status();

    String code();

    String publicMessage();
}
