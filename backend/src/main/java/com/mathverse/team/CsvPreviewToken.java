package com.mathverse.team;

import java.time.Instant;

/**
 * Signed CSV preview token issued after a valid file preview.
 */
public record CsvPreviewToken(
        String token,
        Instant expiresAt
) {
}
