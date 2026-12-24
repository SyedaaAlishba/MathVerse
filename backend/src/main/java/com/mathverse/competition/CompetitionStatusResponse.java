package com.mathverse.competition;

import java.util.UUID;

/**
 * Response for competition status updates.
 */
public record CompetitionStatusResponse(
        UUID competitionId,
        String status
) {
}
