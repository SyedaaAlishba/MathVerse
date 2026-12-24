package com.mathverse.team;

import java.time.Instant;
import java.util.UUID;

/**
 * API response for an admin password reset.
 */
public record TeamPasswordResetResponse(
        UUID teamId,
        String status,
        Instant resetAt
) {
}
