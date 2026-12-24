package com.mathverse.round;

/**
 * Request to adjust the round timer.
 * adjustmentSeconds may be positive or negative, but not zero. Reason is
 * optional free text. Only an authenticated ACTIVE Admin may invoke the operation.
 */
public record RoundTimerAdjustRequest(
        Integer adjustmentSeconds,
        String reason
) {
}
