package com.mathverse.round;

import java.util.UUID;

/**
 * Request to start a round.
 * - Round 1 may start immediately.
 * - Rounds 2–4 require the previous round to be RESULTS_PUBLISHED.
 * - Validates exactly 9 READY questions exist for main round.
 */
public record RoundStartRequest(
        UUID roundId
) {
}