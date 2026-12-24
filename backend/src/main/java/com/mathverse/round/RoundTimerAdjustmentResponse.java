package com.mathverse.round;

import java.time.Instant;
import java.util.UUID;

/** API Specification §12.4 timer-adjustment result. */
public record RoundTimerAdjustmentResponse(
        UUID roundId,
        String status,
        Instant previousDeadlineAt,
        Instant newDeadlineAt,
        Integer adjustmentSeconds,
        Instant adjustedAt
) {
}
