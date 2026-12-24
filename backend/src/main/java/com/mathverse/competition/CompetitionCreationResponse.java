package com.mathverse.competition;

import java.util.UUID;

/**
 * Response for a newly created and initialized competition.
 */
public record CompetitionCreationResponse(
        UUID competitionId,
        String name,
        CompetitionStatus status,
        int roundCount
) {
}
