package com.mathverse.submission;

import java.time.Instant;
import java.util.UUID;

/**
 * Internal service result for an accepted main-round submission.
 *
 * <p>Keeps the persisted entity inside the service layer while still exposing
 * enough scalar data for the controller to build the team-facing response.
 */
public record SubmissionResult(
        UUID submissionId,
        UUID questionId,
        Instant acceptedAt,
        boolean alreadyAccepted
) {
}
