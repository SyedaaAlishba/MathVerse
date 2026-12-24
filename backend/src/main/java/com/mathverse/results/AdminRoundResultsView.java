package com.mathverse.results;

import com.mathverse.round.RoundStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Scoped Admin results for one round of one competition. Team rows contain
 * round aggregates plus cumulative/overall standings. Question-wise details are
 * only available when {@code questionsUnlocked} is true (the round is closed);
 * the per-team detail endpoint enforces that rule on the backend.
 */
public record AdminRoundResultsView(
        UUID competitionId,
        UUID roundId,
        int roundNumber,
        String roundName,
        RoundStatus status,
        Instant closedAt,
        Instant resultsVerifiedAt,
        Instant resultsPublishedAt,
        boolean questionsUnlocked,
        List<TeamScore> teams
) {

    public record TeamScore(
            UUID teamId,
            String teamName,
            int roundPoints,
            int correctAnswers,
            int submittedAnswers,
            int roundRank,
            Integer cumulativePoints,
            Integer overallRank,
            String qualificationStatus,
            Integer qualificationThreshold
    ) {
    }
}
