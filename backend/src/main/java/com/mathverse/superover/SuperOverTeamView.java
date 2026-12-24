package com.mathverse.superover;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Participating-team Super Over projection (API §14.3 {@code GET /team/super-over}).
 * No answer keys, no other-team credentials. Super Over never affects main scores.
 */
public record SuperOverTeamView(
        UUID tieBreakId,
        UUID competitionId,
        TieBreakStatus status,
        short currentQuestionNumber,
        Instant deadlineAt,
        Integer remainingSecondsAtPause,
        UUID winnerTeamId,
        boolean participating,
        List<SuperOverQuestionSlotView> questions,
        List<SuperOverStandingView> standings
) {
}
