package com.mathverse.superover;

import jakarta.validation.constraints.NotNull;

/**
 * Recovery request for a legacy PAUSED Super Over whose {@code pause_cause} is NULL.
 *
 * <p>The authorized Admin selects how the existing pause should be classified:
 * {@link PauseCause#INDEPENDENT} or {@link PauseCause#GLOBAL}. No written reason or
 * note is required. The selected cause is persisted and audited; the Super Over
 * remains PAUSED until the normal pause/resume rules allow a resume.
 */
public record SuperOverPauseCauseRecoveryRequest(
        @NotNull(message = "pauseCause is required")
        PauseCause pauseCause
) {
}
