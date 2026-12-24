package com.mathverse.results;

import com.mathverse.competition.CompetitionStatus;
import com.mathverse.leaderboard.AdminLeaderboardService;
import com.mathverse.round.RoundStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Read-only Admin overview for one competition: round lifecycle state,
 * cumulative standings (existing ranking + qualification rules) and a separate
 * Super Over section. It never includes questions, options, answer keys or
 * submissions.
 */
public record AdminCompetitionResultsView(
        UUID competitionId,
        String competitionName,
        CompetitionStatus status,
        boolean globalPaused,
        List<RoundSummary> rounds,
        List<Standing> standings,
        List<SuperOverResult> superOver
) {

    public record RoundSummary(
            UUID roundId,
            int roundNumber,
            String roundName,
            RoundStatus status,
            Instant closedAt,
            Instant resultsVerifiedAt,
            Instant resultsPublishedAt,
            boolean questionsUnlocked
    ) {
    }

    public record Standing(
            UUID teamId,
            String teamName,
            int cumulativePoints,
            int overallRank,
            String qualificationStatus,
            Integer qualificationThreshold
    ) {
        public Standing {
            if (qualificationStatus == null) {
                qualificationStatus = AdminLeaderboardService.QUALIFICATION_STATUS_NOT_APPLICABLE;
            }
        }
    }

    public record SuperOverResult(
            UUID tieBreakId,
            String status,
            UUID winnerTeamId,
            String winnerTeamName,
            int participantCount,
            int questionCount,
            Instant startedAt,
            Instant deadlineAt,
            Instant closedAt,
            String resolutionNote
    ) {
    }
}
