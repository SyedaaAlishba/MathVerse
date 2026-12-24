package com.mathverse.admin;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Admin operational monitoring snapshot (API Specification §15.2).
 *
 * <p>Permitted operational information only: competition status, current round,
 * active/paused state, participating team count, submission count, pending
 * verification, and health indicators. Never exposes credentials, secrets,
 * answer keys, or other teams' private data.
 */
public record AdminMonitoringResponse(
        String competitionId,
        String competitionName,
        String competitionStatus,
        boolean globalPaused,
        AdminRoundView currentRound,
        long participatingTeamCount,
        long submissionCount,
        long pendingVerificationCount,
        List<AdminHealthIndicator> healthIndicators
) {

    /**
     * Current (or most recent in-flight) round view for monitoring.
     */
    public record AdminRoundView(
            UUID roundId,
            String roundName,
            Short roundNumber,
            String status,
            Instant deadlineAt,
            Integer remainingSeconds
    ) {
    }

    /**
     * Named health indicator with a coarse status (for example ROUND_CLOSURE).
     */
    public record AdminHealthIndicator(
            String code,
            String status
    ) {
    }
}
