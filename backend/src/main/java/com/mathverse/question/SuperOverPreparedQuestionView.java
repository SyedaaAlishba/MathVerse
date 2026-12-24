package com.mathverse.question;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Admin-only discovery projection for prepared {@code SUPER_OVER} questions
 * (scope {@code SUPER_OVER}, status {@code READY}, HARD, zero point-bank value).
 * <p>
 * Contains only the fields needed to display and select questions for Super Over
 * publication through {@code POST /api/v1/admin/questions/publish-super-over}
 * ({@code { "questionIds": [...] }}, one or two distinct IDs).
 * <p>
 * Correct answers ({@code isCorrect}), answer keys, per-question awarded
 * points, secrets, or JPA entities are intentionally NOT exposed.
 */
public record SuperOverPreparedQuestionView(
        UUID id,
        QuestionScope questionScope,
        String questionText,
        ContentFormat contentFormat,
        String mediaUrl,
        String mediaAltText,
        QuestionDifficulty difficulty,
        Integer points,
        QuestionStatus status,
        Instant createdAt,
        List<TeamQuestionView.TeamQuestionOptionView> options
) {
}
