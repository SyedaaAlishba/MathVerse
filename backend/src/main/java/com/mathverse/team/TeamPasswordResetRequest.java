package com.mathverse.team;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for admin team password resets. The temporary password is supplied
 * by the admin and never returned in responses. The reason is mandatory and is
 * recorded in the audit log.
 */
public record TeamPasswordResetRequest(
        @NotBlank(message = "must not be blank")
        String newTemporaryPassword,
        @NotBlank(message = "must not be blank")
        @Size(max = 500, message = "must be 500 characters or fewer")
        String reason
) {
}
