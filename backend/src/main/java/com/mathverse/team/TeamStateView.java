package com.mathverse.team;

import java.time.Instant;
import java.util.UUID;

/**
 * Team-facing competition state (API Specification v1.2 §6.3 GET /team/state).
 * Server time and shared round state are authoritative; any client timer is
 * display-only. Contains no answer keys, per-question points, or other teams'
 * data.
 */
public record TeamStateView(
        Instant serverTime,
        String competitionStatus,
        TeamRoundView round,
        TeamParticipationView participation,
        boolean paused
) {
    /** Current shared round. */
    public record TeamRoundView(
            UUID roundId,
            int roundNumber,
            String name,
            String status,
            Instant deadlineAt,
            int remainingSeconds
    ) {
    }

    /** This team's own participation status for the current round. */
    public record TeamParticipationView(
            String status,
            Integer eliminatedAtRoundNumber,
            String eliminatedAtRoundName,
            Integer cumulativePoints,
            Integer requiredPoints
    ) {
        public TeamParticipationView(String status) {
            this(status, null, null, null, null);
        }
    }
}
