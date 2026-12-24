package com.mathverse.superover;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Administrative Super Over projection (API §14.2 {@code GET /admin/super-over/{tieBreakId}}).
 * No answer keys, no passwords/secrets.
 */
public record SuperOverAdminView(
        UUID tieBreakId,
        UUID competitionId,
        TieBreakStatus status,
        PauseCause pauseCause,
        short currentQuestionNumber,
        Instant startedAt,
        Instant deadlineAt,
        Integer remainingSecondsAtPause,
        Instant closedAt,
        UUID winnerTeamId,
        String resolutionNote,
        List<SuperOverParticipantView> participants,
        List<SuperOverQuestionSlotView> questions
) {
}
