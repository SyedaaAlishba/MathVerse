package com.mathverse.auth;

/**
 * Successful logout response. Contains no session identifier or security internals.
 */
public record LogoutResponse(String message) {
}
