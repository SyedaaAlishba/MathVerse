package com.mathverse.superover;

import java.util.UUID;

/**
 * Admin Super Over eligibility preview entry for a team that participated in
 * Round 4 but is <em>not</em> Super Over eligible, with a human-readable reason.
 * <p>
 * Correct-answer counts are exposed only on this authorized ADMIN discovery
 * projection; they never appear on the normal leaderboard or team views.
 * No answer keys, secrets, or JPA entities are exposed.
 */
public record SuperOverIneligibleTeamView(
        UUID teamId,
        String teamName,
        int cumulativeScore,
        int round4CorrectAnswers,
        String reason
) {
}
