package com.mathverse.auth;

/**
 * Public, non-sensitive session probe response.
 *
 * <p>The browser bootstrap uses this endpoint to distinguish an anonymous visitor
 * from an authenticated session before calling the protected {@code /auth/me}
 * identity endpoint. It intentionally contains no identity, role, credential, or
 * session material.
 */
public record AuthSessionResponse(boolean authenticated) {
}
