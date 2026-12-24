package com.mathverse.superover;

import java.util.UUID;

/**
 * Admin Super Over eligibility preview entry for a team that remains tied
 * at the maximum cumulative score after the Round 4 correct-answer comparison.
 * <p>
 * Correct-answer counts are exposed only on this authorized ADMIN discovery
 * projection; they never appear on the normal leaderboard or team views.
 * No answer keys, secrets, or JPA entities are exposed.
 */
public record SuperOverEligibilityTeamView(
        UUID teamId,
        String teamName,
        int cumulativeScore,
        int round4CorrectAnswers
) {
}
