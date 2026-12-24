package com.mathverse.question;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Admin-facing question view including answer-key fields.
 * <p>
 * Returned only to ADMIN-authorized endpoints. Answer keys ({@code isCorrect})
 * are never exposed through team projections such as {@link TeamQuestionView}.
 */
public record AdminQuestionView(
        UUID id,
        UUID roundId,
        QuestionScope questionScope,
        String questionText,
        String explanation,
        ContentFormat contentFormat,
        String mediaUrl,
        String mediaAltText,
        QuestionDifficulty difficulty,
        Integer points,
        QuestionStatus status,
        Instant createdAt,
        Instant updatedAt,
        List<AdminQuestionOptionView> options
) {

    /**
     * Admin-facing option view; {@code isCorrect} carries the answer key.
     */
    public record AdminQuestionOptionView(
            UUID id,
            OptionLabel optionLabel,
            String optionText,
            ContentFormat contentFormat,
            String mediaUrl,
            String mediaAltText,
            boolean isCorrect
    ) {
    }
}
