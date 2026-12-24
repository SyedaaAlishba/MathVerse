package com.mathverse.leaderboard;

import java.util.UUID;

/**
 * Public leaderboard entry for a team.
 * <p>
 * Contains only permitted public data: team identifier, team name, cumulative
 * points and competition rank. Answer keys, per-round details and internal
 * scoring fields are intentionally omitted.
 */
public record LeaderboardEntry(
        UUID teamId,
        String teamName,
        Integer cumulativePoints,
        Integer rank,
        String qualificationStatus,
        Integer qualificationThreshold,
        Boolean superOverWinner
) {
    public LeaderboardEntry(UUID teamId, String teamName, Integer cumulativePoints, Integer rank) {
        this(teamId, teamName, cumulativePoints, rank, null, null, false);
    }
}
