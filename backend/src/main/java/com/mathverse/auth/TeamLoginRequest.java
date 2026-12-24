package com.mathverse.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/v1/auth/team/login} (API Specification §3.4).
 *
 * <p>Field names follow the approved contract example ({@code loginId}, {@code password}).
 * The password cap only bounds request size and is never used for trimming or
 * normalization — passwords reach BCrypt exactly as supplied.
 */
public record TeamLoginRequest(
        @NotBlank @Size(max = 100) String loginId,
        @NotBlank @Size(max = 1024) String password) {
}
