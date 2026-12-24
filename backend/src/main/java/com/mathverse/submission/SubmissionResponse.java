package com.mathverse.submission;

import java.time.Instant;
import java.util.UUID;

/**
 * Team answer submission confirmation (API Specification §8.3).
 *
 * <p>This DTO confirms acceptance only. It intentionally contains no correctness
 * flag, awarded points, score, or answer-key information.
 */
public record SubmissionResponse(
        String status,
        UUID submissionId,
        UUID questionId,
        Instant acceptedAt,
        boolean alreadyAccepted
) {
}
