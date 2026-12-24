package com.mathverse.superover;

import java.util.List;
import java.util.UUID;

/** Admin selection and one overall duration for a verified Round 4 tie. */
public record SuperOverCreationRequest(
        UUID competitionId,
        List<UUID> participantTeamIds,
        Integer durationSeconds
) {
}
