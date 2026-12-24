package com.mathverse.superover;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Resolution request for an UNRESOLVED Super Over (API §14.4).
 *
 * <p>The authorized admin selects the winning team from among the eligible
 * participating teams and provides a mandatory resolution note. The winner team
 * must be a registered participant of the tie break.
 */
public record SuperOverResolutionRequest(
        @NotNull(message = "resolutionNote is required")
        String resolutionNote,
        UUID winnerTeamId
) {
}
