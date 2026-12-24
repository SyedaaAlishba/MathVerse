package com.mathverse.superover;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/**
 * Super Over answer submission (API §14.3 {@code POST /team/super-over/questions/{tieBreakQuestionId}/submissions}).
 *
 * <p>The slot is identified by the {@code tieBreakQuestionId} path variable; the body carries
 * only the selected option. The browser never supplies team, correctness, points,
 * timestamps, or deadline decisions. The question is derived server-side from the
 * slot, not from the client.
 */
public record SuperOverSubmissionRequest(
        @NotNull(message = "selectedOptionId is required")
        UUID selectedOptionId
) {
}
