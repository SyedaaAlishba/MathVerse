package com.mathverse.submission;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/**
 * Team answer submission request (API Specification §8.2).
 *
 * <p>The question is identified by the URL path. The browser supplies only the
 * selected option; it never supplies the team, correctness, awarded points,
 * timestamps, or deadline decisions.
 */
public record SubmissionRequest(
        @NotNull(message = "selectedOptionId is required")
        UUID selectedOptionId
) {
}
