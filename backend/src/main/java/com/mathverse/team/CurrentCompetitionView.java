package com.mathverse.team;

import java.util.UUID;

/**
 * Current-competition discovery for teams (no manual {@code competitionId}
 * required). Contains only permitted competition information; never secrets or
 * answer keys.
 */
public record CurrentCompetitionView(
        UUID competitionId,
        String name,
        String status,
        boolean paused
) {
}
