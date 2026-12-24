package com.mathverse.team;

import java.time.Instant;
import java.util.UUID;

/**
 * Team DTO for admin responses. Never contains password hash or raw password.
 */
public record TeamDto(
        UUID teamId,
        String teamLoginId,
        String teamName,
        String registrationReference,
        String status,
        long memberCount,
        Instant createdAt,
        Instant updatedAt
) {
}
