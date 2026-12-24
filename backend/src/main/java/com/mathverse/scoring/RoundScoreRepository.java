package com.mathverse.scoring;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoundScoreRepository extends JpaRepository<RoundScore, UUID> {

    Optional<RoundScore> findByRoundIdAndTeamId(UUID roundId, UUID teamId);

    List<RoundScore> findByRoundIdOrderByTotalPointsDesc(UUID roundId);

    List<RoundScore> findByTeamId(UUID teamId);

    /**
     * Aggregates cumulative points per active team for a single competition from
     * the persisted {@code round_scores} table (Super Over rows are excluded
     * because Super Over uses {@code tie_break}, not {@code round_scores}).
     * <p>
     * Results are scoped to {@code competitionId} by joining {@code round_scores}
     * to {@code rounds} (filtered by {@code rounds.competition_id}) so active
     * teams from unrelated competitions never leak into the leaderboard. Teams
     * are scoped to the competition via {@code round_participation} membership
     * (teams have no {@code competition_id} of their own); participating teams
     * without any score row still appear with zero points.
     * <p>
     * Each row is {@code [teamId (UUID), teamName (String), cumulativePoints (Long)]}.
     * Results are ordered by cumulative points descending so the service can
     * assign competition ranks.
     */
    @Query(value = """
            SELECT t.id AS team_id,
                   t.team_name AS team_name,
                   COALESCE(SUM(rs.total_points), 0) AS cumulative_points
            FROM teams t
            JOIN round_participation rp ON rp.team_id = t.id
            JOIN rounds r ON r.id = rp.round_id AND r.competition_id = ?1
            LEFT JOIN round_scores rs ON rs.team_id = t.id AND rs.round_id = r.id
            WHERE t.status = 'ACTIVE'
            GROUP BY t.id, t.team_name
            ORDER BY cumulative_points DESC, t.team_name
            """, nativeQuery = true)
    List<Object[]> findCumulativePointsByActiveTeams(UUID competitionId);
}
