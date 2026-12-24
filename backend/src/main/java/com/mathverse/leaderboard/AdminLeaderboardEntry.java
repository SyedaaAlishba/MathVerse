package com.mathverse.leaderboard;

import java.util.UUID;

/**
 * Admin-only leaderboard projection. Ranking and scores come unchanged from
 * {@link LeaderboardService}; qualification reflects persisted verification
 * records only. Super Over points are not included. The winner is promoted to
 * the first row by {@link LeaderboardService} and flagged here so the badge
 * renders beside the winning team's name.
 */
public record AdminLeaderboardEntry(
        UUID teamId,
        String teamName,
        Integer cumulativePoints,
        Integer rank,
        String qualificationStatus,
        Integer qualificationThreshold,
        Boolean superOverWinner
) {
    public AdminLeaderboardEntry(UUID teamId, String teamName, Integer cumulativePoints, Integer rank,
                                 String qualificationStatus, Integer qualificationThreshold) {
        this(teamId, teamName, cumulativePoints, rank, qualificationStatus, qualificationThreshold, false);
    }
}
