package com.mathverse.leaderboard;

import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.superover.TieBreakStatus;
import com.mathverse.team.TeamCompetitionResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Computes the cumulative competition leaderboard from persisted score data only.
 * <p>
 * Ranking rules (approved DDD / API / QA baseline, superseding PRD §11.1):
 * <ul>
 *   <li>Sort by cumulative points descending.</li>
 *   <li>Equal points receive equal rank (competition ranking: 1, 2, 2, 4).</li>
 *   <li>Correct-answer count is not a ranking criterion.</li>
 *   <li>Submission speed is not a ranking criterion.</li>
 *   <li>Super Over points are excluded (Super Over uses {@code tie_break}, not
 *       {@code round_scores}, so no Super Over rows are summed).</li>
 * </ul>
 * <p>
 * The leaderboard is calculated from the transactionally maintained
 * {@code round_scores} aggregates. It never relies on stale client-side values.
 * Only {@code teams.status = 'ACTIVE'} teams are visible on the public
 * leaderboard; inactive teams are excluded.
 */
@Service
public class LeaderboardService {

    private final RoundScoreRepository roundScoreRepository;
    private final TeamCompetitionResolver teamCompetitionResolver;
    private final QualificationRepository qualificationRepository;
    private final TieBreakRepository tieBreakRepository;
    private final CompetitionRepository competitionRepository;

    @Autowired
    public LeaderboardService(RoundScoreRepository roundScoreRepository,
                              TeamCompetitionResolver teamCompetitionResolver,
                              QualificationRepository qualificationRepository,
                              TieBreakRepository tieBreakRepository,
                              CompetitionRepository competitionRepository) {
        this.roundScoreRepository = roundScoreRepository;
        this.teamCompetitionResolver = teamCompetitionResolver;
        this.qualificationRepository = qualificationRepository;
        this.tieBreakRepository = tieBreakRepository;
        this.competitionRepository = competitionRepository;
    }

    public LeaderboardService(RoundScoreRepository roundScoreRepository,
                              TeamCompetitionResolver teamCompetitionResolver) {
        this(roundScoreRepository, teamCompetitionResolver, null, null, null);
    }

    /**
     * Returns the public leaderboard for the given competition, sorted by
     * cumulative points descending with competition ranking (equal points =
     * equal rank). Results are scoped to {@code competitionId}.
     * <p>
     * The {@link LeaderboardEntry#superOverWinner()} field is set to {@code true}
     * for the team that won the Super Over (if the Super Over status is
     * {@link com.mathverse.superover.TieBreakStatus#COMPLETED} with a valid winner),
     * and that team is promoted to the first row of the leaderboard. No winner
     * badge or reordering is applied for ACTIVE, PAUSED or UNRESOLVED Super Over
     * states.
     */
    @Transactional(readOnly = true)
    public List<LeaderboardEntry> getLeaderboard(UUID competitionId) {
        List<Object[]> rows = roundScoreRepository.findCumulativePointsByActiveTeams(competitionId);
        List<LeaderboardEntry> entries = rank(rows);

        // Determine Super Over winner status for this competition
        boolean hasCompletedSuperOver = false;
        UUID winnerTeamId = null;
        if (tieBreakRepository != null) {
            List<TieBreak> tieBreaks = tieBreakRepository.findByCompetitionId(competitionId);
            for (TieBreak tieBreak : tieBreaks) {
                if (tieBreak.getStatus() == TieBreakStatus.COMPLETED && tieBreak.getWinnerTeam() != null) {
                    hasCompletedSuperOver = true;
                    winnerTeamId = tieBreak.getWinnerTeam().getId();
                    break;
                }
            }
        }

        // Mark the Super Over winner entry and promote it to the first row.
        // Score and competition rank are preserved unchanged; only display order changes.
        if (hasCompletedSuperOver && winnerTeamId != null) {
            markAndPromoteSuperOverWinner(entries, winnerTeamId);
        }

        return entries;
    }

    /**
     * Team-facing leaderboard: only ACTIVE teams; team identity comes from the
     * authenticated principal; correct competition is verified. When
     * {@code requestedCompetitionId} is {@code null}, the team's current
     * competition is discovered automatically — no manual {@code competitionId}
     * is required. When supplied, it must match the team's competition.
     * <p>
     * Ranking is unchanged: cumulative points descending, equal points = equal
     * rank (1,2,2,4), no other tie-breaker, Super Over excluded; only permitted
     * public fields are returned.
     *
     * @param teamId authenticated team id (principal), never client-supplied body data
     * @param requestedCompetitionId optional explicit competition; {@code null} = current
     */
    @Transactional(readOnly = true)
    public List<LeaderboardEntry> getLeaderboardForTeam(UUID teamId, UUID requestedCompetitionId) {
        teamCompetitionResolver.requireActiveTeam(teamId);
        com.mathverse.competition.Competition competition =
                teamCompetitionResolver.resolveCompetition(teamId, requestedCompetitionId);
        UUID competitionId = competition.getId();
        if (competitionId == null) {
            throw new ForbiddenOperationException("Team is not in the correct competition");
        }
        List<LeaderboardEntry> ranked = rank(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId));
        ranked = overlayQualificationStatus(competitionId, ranked);

        // Determine Super Over winner status for this competition
        boolean hasCompletedSuperOver = false;
        UUID winnerTeamId = null;
        if (tieBreakRepository != null) {
            List<TieBreak> tieBreaks = tieBreakRepository.findByCompetitionId(competitionId);
            for (TieBreak tieBreak : tieBreaks) {
                if (tieBreak.getStatus() == TieBreakStatus.COMPLETED && tieBreak.getWinnerTeam() != null) {
                    hasCompletedSuperOver = true;
                    winnerTeamId = tieBreak.getWinnerTeam().getId();
                    break;
                }
            }
        }

        // Mark the Super Over winner entry and promote it to the first row.
        // Score and competition rank are preserved unchanged; only display order changes.
        if (hasCompletedSuperOver && winnerTeamId != null) {
            markAndPromoteSuperOverWinner(ranked, winnerTeamId);
        }

        return ranked;
    }

    /**
     * Marks the Super Over winner entry ({@code superOverWinner = true}) and
     * promotes it to the first row of the leaderboard. The winner's score and
     * competition rank are preserved unchanged; only the display order changes.
     * The remaining entries keep their existing relative order.
     * <p>
     * Callers only pass a non-null {@code winnerTeamId} for a
     * {@link TieBreakStatus#COMPLETED} Super Over with a valid winner, so
     * {@code ACTIVE}, {@code PAUSED} and {@code UNRESOLVED} states are never
     * reordered.
     */
    private static void markAndPromoteSuperOverWinner(List<LeaderboardEntry> entries, UUID winnerTeamId) {
        for (int i = 0; i < entries.size(); i++) {
            LeaderboardEntry entry = entries.get(i);
            if (entry.teamId().equals(winnerTeamId)) {
                entries.set(i, new LeaderboardEntry(
                        entry.teamId(),
                        entry.teamName(),
                        entry.cumulativePoints(),
                        entry.rank(),
                        entry.qualificationStatus(),
                        entry.qualificationThreshold(),
                        true
                ));
                // Promote the winner to position 1 (first displayed row). Rank
                // and score stay unchanged; only display order changes.
                if (i != 0) {
                    LeaderboardEntry winner = entries.remove(i);
                    entries.add(0, winner);
                }
                break;
            }
        }
    }

    private List<LeaderboardEntry> overlayQualificationStatus(UUID competitionId, List<LeaderboardEntry> ranked) {
        if (qualificationRepository == null || ranked == null || ranked.isEmpty()) {
            return ranked;
        }
        Map<UUID, Qualification> latest = new HashMap<>();
        for (Qualification qualification : qualificationRepository.findAll()) {
            if (qualification == null || qualification.getTeam() == null || qualification.getTeam().getId() == null) {
                continue;
            }
            var round = qualification.getRound();
            if (round == null || round.getCompetition() == null || round.getCompetition().getId() == null) {
                continue;
            }
            if (!competitionId.equals(round.getCompetition().getId())) {
                continue;
            }
            UUID tid = qualification.getTeam().getId();
            Qualification previous = latest.get(tid);
            int roundNumber = round.getRoundNumber() == null ? 0 : round.getRoundNumber();
            int prevRoundNumber = previous == null || previous.getRound() == null || previous.getRound().getRoundNumber() == null
                    ? -1 : previous.getRound().getRoundNumber();
            if (previous == null || roundNumber > prevRoundNumber) {
                latest.put(tid, qualification);
            }
        }

        List<LeaderboardEntry> enriched = new ArrayList<>(ranked.size());
        for (LeaderboardEntry entry : ranked) {
            Qualification q = latest.get(entry.teamId());
            String status = "NOT_APPLICABLE";
            Integer threshold = null;
            if (q != null) {
                status = Boolean.TRUE.equals(q.getQualified()) ? "QUALIFIED" : "ELIMINATED";
                threshold = q.getRequiredPoints();
            }
            enriched.add(new LeaderboardEntry(entry.teamId(), entry.teamName(), entry.cumulativePoints(), entry.rank(), status, threshold, false));
        }
        return enriched;
    }

    private static List<LeaderboardEntry> rank(List<Object[]> rows) {
        List<LeaderboardEntry> entries = new ArrayList<>(rows.size());
        int rank = 0;
        Integer previousPoints = null;
        int position = 0;

        for (Object[] row : rows) {
            position++;
            UUID teamId = (UUID) row[0];
            String teamName = (String) row[1];
            Long cumulative = (Long) row[2];
            Integer points = cumulative.intValue();

            // Competition ranking: rank equals the position unless the points tie
            // with the previous entry, in which case the previous rank is reused.
            if (previousPoints == null || !previousPoints.equals(points)) {
                rank = position;
            }
            entries.add(new LeaderboardEntry(teamId, teamName, points, rank));
            previousPoints = points;
        }

        return entries;
    }
}
