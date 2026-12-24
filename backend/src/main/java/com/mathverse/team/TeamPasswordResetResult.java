package com.mathverse.team;

import java.time.Instant;
import java.util.UUID;

/**
 * Result of an admin password reset. Contains no password or hash material.
 */
public record TeamPasswordResetResult(
        UUID teamId,
        Instant resetAt
) {
}
