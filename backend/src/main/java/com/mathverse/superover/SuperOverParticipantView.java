package com.mathverse.superover;

import java.util.UUID;

/** Team-safe participant projection (no credentials, no answer keys). */
public record SuperOverParticipantView(
        UUID teamId,
        String teamName
) {
}
