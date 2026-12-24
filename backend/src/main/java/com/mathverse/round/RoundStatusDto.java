package com.mathverse.round;

import java.time.Instant;
import java.util.UUID;

/**
 * Light DTO for round status, returned by the controller.
 */
public record RoundStatusDto(
        UUID roundId,
        String roundName,
        Short roundNumber,
        RoundStatus status,
        Integer durationSeconds,
        Instant startedAt,
        Instant deadlineAt,
        Instant pausedAt,
        Integer remainingSecondsAtPause,
        Instant closedAt,
        Instant resultsVerifiedAt,
        UUID resultsVerifiedBy,
        Instant resultsPublishedAt,
        UUID resultsPublishedBy
) {
}