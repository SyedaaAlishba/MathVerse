package com.mathverse.team;

import com.mathverse.leaderboard.LeaderboardEntry;

import java.util.List;
import java.util.UUID;

/**
 * Team dashboard (API Specification v1.2 §6.3 GET /team/dashboard; PRD §6.2).
 * Contains only the authenticated team's permitted information: own identity,
 * competition status, current round + participation, own published results and
 * cumulative points, qualification status, and the public leaderboard. No
 * answer keys or other teams' private data.
 */
public record TeamDashboardView(
        TeamIdentityView team,
        CompetitionView competition,
        TeamStateView state,
        List<TeamRoundResultView> results,
        int cumulativePoints,
        TeamRoundResultView.TeamQualificationView qualification,
        List<LeaderboardEntry> leaderboard
) {
    /** Permitted team identity. */
    public record TeamIdentityView(
            UUID teamId,
            String teamName,
            String loginId
    ) {
    }

    /** Competition status summary. */
    public record CompetitionView(
            UUID competitionId,
            String name,
            String status,
            boolean paused
    ) {
    }
}
