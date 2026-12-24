package com.mathverse.round;

/**
 * Request to adjust the round timer.
 * No mandatory reason; admin-only; no Event Lead approval needed.
 */
public record RoundAdjustTimerRequest(
        Integer adjustmentSeconds,   // required; must be positive
        String reason                // optional, free-form; may be null
) {
}
