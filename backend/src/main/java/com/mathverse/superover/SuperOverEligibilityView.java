package com.mathverse.superover;

import com.mathverse.round.RoundStatus;

import java.util.List;
import java.util.UUID;

/**
 * Admin-only Super Over eligibility preview (approved Super Over workflow,
 * API addendum §6; DDD §11.7.1): after Round 4 results are verified or
 * published, teams are evaluated on cumulative score across Rounds 1–4.
 * Teams tied at the maximum cumulative score are compared on Round 4
 * correct-answer counts; only teams still tied after that comparison are
 * Super Over eligible. Teams that participated in Round 4 but did not remain
 * tied are listed as ineligible with a reason, so the Admin can see why they
 * were excluded.
 * <p>
 * Nothing is enrolled automatically; an authorized ACTIVE Admin manually
 * selects at least two eligible teams on Super Over creation. No answer keys,
 * per-question correctness, per-question points, secrets, or JPA entities are
 * exposed. Correct-answer counts are exposed only to ADMINs here and never on
 * the normal leaderboard or team APIs.
 */
public record SuperOverEligibilityView(
        UUID competitionId,
        RoundStatus round4Status,
        int maxCumulativeScore,
        int round4CorrectAnswers,
        List<SuperOverEligibilityTeamView> eligibleTeams,
        List<SuperOverIneligibleTeamView> ineligibleTeams
) {
}
