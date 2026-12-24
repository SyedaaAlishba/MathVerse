package com.mathverse.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/v1/auth/admin/login} (API Specification §3.4).
 *
 * <p>Field names and limits follow the approved contract: identifiers are capped at the
 * {@code admin_users.username} column width (100); the password cap only bounds request
 * size and is never used for trimming or normalization — passwords reach BCrypt exactly
 * as supplied.
 */
public record AdminLoginRequest(
        @NotBlank @Size(max = 100) String username,
        @NotBlank @Size(max = 1024) String password) {
}
