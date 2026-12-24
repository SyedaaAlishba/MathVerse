package com.mathverse.submission;

import java.util.UUID;

/** Minimal team-owned submission state; contains no scoring or correctness data. */
public record TeamAcceptedSubmissionView(
        UUID questionId,
        UUID selectedOptionId,
        String status
) {
}
