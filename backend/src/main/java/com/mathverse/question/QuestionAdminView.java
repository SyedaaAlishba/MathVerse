package com.mathverse.question;

import java.time.Instant;
import java.util.UUID;

/**
 * Admin-facing question view.
 * <p>
 * Intentionally omits answer-key fields ({@code isCorrect} on options) and does
 * not expose JPA entities or {@code AdminUser} objects — only primitive/UUID/instant
 * data safe to return to an admin client.
 */
public record QuestionAdminView(
        UUID id,
        UUID roundId,
        QuestionScope questionScope,
        String questionText,
        ContentFormat contentFormat,
        String mediaUrl,
        String mediaAltText,
        QuestionDifficulty difficulty,
        Integer points,
        QuestionStatus status,
        Instant createdAt,
        Instant updatedAt
) {
}
