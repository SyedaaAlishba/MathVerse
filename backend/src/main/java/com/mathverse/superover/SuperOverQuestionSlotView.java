package com.mathverse.superover;

import java.time.Instant;
import java.util.UUID;

/**
 * Projection of a Super Over question slot. Never exposes answer keys
 * ({@code is_correct}) or per-question points; Super Over awards 0 points.
 */
public record SuperOverQuestionSlotView(
        UUID tieBreakQuestionId,
        short questionNumber,
        UUID questionId,
        int durationSeconds,
        Instant startedAt,
        Instant deadlineAt,
        Instant closedAt
) {
}
