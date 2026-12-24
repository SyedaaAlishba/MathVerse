package com.mathverse.auth;

/**
 * Safe CSRF bootstrap response (API Specification §3.3).
 *
 * @param token         the masked CSRF token to return to the client
 * @param headerName    request header that must carry the token
 * @param parameterName request parameter that may carry the token
 */
public record CsrfTokenResponse(
        String token,
        String headerName,
        String parameterName) {
}
