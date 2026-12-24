package com.mathverse.question;

import java.util.List;
import java.util.UUID;

/**
 * Result of {@link QuestionService#validateRoundQuestions(UUID)} for a round.
 *
 * @param roundId round whose questions were checked
 * @param valid   {@code true} when every check passed
 * @param errors  human-readable validation failures; empty when {@code valid}
 */
public record QuestionValidationResult(
        UUID roundId,
        boolean valid,
        List<String> errors
) {
}
