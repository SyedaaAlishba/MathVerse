package com.mathverse.team;

import java.time.Instant;
import java.util.List;

/**
 * Response for a secure CSV preview/confirm workflow step.
 */
public record TeamImportPreviewResponse(
        String fileHash,
        String token,
        Instant expiresAt,
        int rowCount,
        boolean valid,
        List<TeamImportTeamView> teams,
        List<CsvRowError> errors
) {
}
