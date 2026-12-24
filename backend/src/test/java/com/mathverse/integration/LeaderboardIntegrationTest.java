package com.mathverse.integration;

import com.mathverse.leaderboard.LeaderboardEntry;
import com.mathverse.leaderboard.LeaderboardService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real-PostgreSQL verification of the cumulative leaderboard.
 *
 * <p>Covers, on the real database (Flyway schema, constraints included):
 * <ul>
 *   <li>cumulative points = SUM(round_scores.total_points) across rounds of the
 *       requested competition;</li>
 *   <li>results are scoped to {@code competitionId} -- teams and scores from
 *       unrelated competitions are excluded;</li>
 *   <li>sort by cumulative points descending;</li>
 *   <li>equal points receive equal rank (competition ranking 1, 2, 2, 4);</li>
 *   <li>no secondary tie-breaker;</li>
 *   <li>teams with no score rows appear with zero points;</li>
 *   <li>only {@code teams.status = 'ACTIVE'} teams are visible.</li>
 * </ul>
 *
 * Gated on {@code TEST_DB_PASSWORD} like the other DB integration tests; skipped
 * when it is unset.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "TEST_DB_PASSWORD", matches = ".+")
class LeaderboardIntegrationTest {

    @DynamicPropertySource
    static void enforceMathverseTestDatasource(DynamicPropertyRegistry registry) {
        IsolatedTestSchema.enforceDirectYmlMathverseTestDatasource(registry);
    }

    private static final String TEST_DATASOURCE_URL = "jdbc:postgresql://localhost:5432/mathverse_test";

    @Autowired
    private LeaderboardService leaderboardService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void leaderboard_ranksTeamsByCumulativePointsWithEqualRanks() {
        UUID competitionId = insertCompetition("comp-leaderboard");

        UUID teamA = insertTeam(competitionId, "team-a", "Team A");
        UUID teamB = insertTeam(competitionId, "team-b", "Team B");
        UUID teamC = insertTeam(competitionId, "team-c", "Team C");
        UUID teamD = insertTeam(competitionId, "team-d", "Team D");
        UUID teamE = insertTeam(competitionId, "team-e", "Team E");

        UUID round1 = insertRound(competitionId, (short) 1, "Round 1");
        UUID round2 = insertRound(competitionId, (short) 2, "Round 2");

        // Every team participates in the competition (round_participation is the
        // team<->competition link; teams have no competition_id of their own).
        insertRoundParticipation(round1, teamA);
        insertRoundParticipation(round1, teamB);
        insertRoundParticipation(round1, teamC);
        insertRoundParticipation(round1, teamD);
        insertRoundParticipation(round1, teamE);
        insertRoundParticipation(round2, teamA);
        insertRoundParticipation(round2, teamB);
        insertRoundParticipation(round2, teamC);
        insertRoundParticipation(round2, teamD);
        insertRoundParticipation(round2, teamE);

        // A: 1000 + 500 = 1500   B: 900   C: 900   D: 800   E: no rows -> 0
        insertRoundScore(round1, teamA, 1000, 10, 10);
        insertRoundScore(round2, teamA, 500, 5, 5);
        insertRoundScore(round1, teamB, 900, 9, 9);
        insertRoundScore(round1, teamC, 900, 9, 9);
        insertRoundScore(round1, teamD, 800, 8, 8);

        List<LeaderboardEntry> result = leaderboardService.getLeaderboard(competitionId);

        assertThat(result).hasSize(5);

        assertThat(result.get(0).teamId()).isEqualTo(teamA);
        assertThat(result.get(0).cumulativePoints()).isEqualTo(1500);
        assertThat(result.get(0).rank()).isEqualTo(1);

        assertThat(result.get(1).teamId()).isEqualTo(teamB);
        assertThat(result.get(1).cumulativePoints()).isEqualTo(900);
        assertThat(result.get(1).rank()).isEqualTo(2);

        assertThat(result.get(2).teamId()).isEqualTo(teamC);
        assertThat(result.get(2).cumulativePoints()).isEqualTo(900);
        assertThat(result.get(2).rank()).isEqualTo(2); // equal points -> equal rank

        assertThat(result.get(3).teamId()).isEqualTo(teamD);
        assertThat(result.get(3).cumulativePoints()).isEqualTo(800);
        assertThat(result.get(3).rank()).isEqualTo(4); // competition ranking skips 3

        assertThat(result.get(4).teamId()).isEqualTo(teamE);
        assertThat(result.get(4).cumulativePoints()).isEqualTo(0); // no score rows
        assertThat(result.get(4).rank()).isEqualTo(5);
    }

    @Test
    void leaderboard_excludesInactiveTeams() {
        UUID competitionId = insertCompetition("comp-inactive");

        UUID activeTeam = insertTeam(competitionId, "team-active", "Active Team");
        UUID inactiveTeam = insertTeam(competitionId, "team-inactive", "Inactive Team", "INACTIVE");

        UUID round1 = insertRound(competitionId, (short) 1, "Round 1");
        insertRoundParticipation(round1, activeTeam);
        insertRoundParticipation(round1, inactiveTeam);

        insertRoundScore(round1, activeTeam, 400, 4, 4);

        List<LeaderboardEntry> result = leaderboardService.getLeaderboard(competitionId);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).teamId()).isEqualTo(activeTeam);
        assertThat(result.get(0).cumulativePoints()).isEqualTo(400);
        assertThat(result.get(0).rank()).isEqualTo(1);
    }

    @Test
    void leaderboard_excludesTeamsFromUnrelatedCompetitions() {
        UUID compOneId = insertCompetition("comp-one");
        UUID compTwoId = insertCompetition("comp-two");

        // Unrelated competition with a high-scoring active team that must not leak in.
        UUID unrelatedTeam = insertTeam(compTwoId, "team-unrelated", "Unrelated Team");
        UUID unrelatedRound = insertRound(compTwoId, (short) 1, "Unrelated Round 1");
        insertRoundParticipation(unrelatedRound, unrelatedTeam);
        insertRoundScore(unrelatedRound, unrelatedTeam, 9999, 99, 99);

        // Competition under test: one active team with a modest score.
        UUID teamOne = insertTeam(compOneId, "team-one", "Team One");
        UUID roundOne = insertRound(compOneId, (short) 1, "Round 1");
        insertRoundParticipation(roundOne, teamOne);
        insertRoundScore(roundOne, teamOne, 500, 5, 5);

        List<LeaderboardEntry> result = leaderboardService.getLeaderboard(compOneId);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).teamId()).isEqualTo(teamOne);
        assertThat(result.get(0).cumulativePoints()).isEqualTo(500);
        assertThat(result.get(0).rank()).isEqualTo(1);
        assertThat(result).extracting(LeaderboardEntry::teamId)
                .doesNotContain(unrelatedTeam);
    }

    // ---------------------------------------------------------------- fixtures

    private UUID insertCompetition(String marker) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO competitions (id, name, status, created_at, updated_at)
                VALUES (?::uuid, ?, 'COMPLETED', now(), now())
                """, id, marker + "-competition");
        return id;
    }

    private UUID insertTeam(UUID competitionId, String login, String name) {
        return insertTeam(competitionId, login, name, "ACTIVE");
    }

    private UUID insertTeam(UUID competitionId, String login, String name, String status) {
        UUID id = UUID.randomUUID();
        // Append a per-invocation UUID suffix so team_login_id stays unique across
        // repeated test runs (teams are append-only and never cleaned up between runs).
        String uniqueLogin = login + "-" + UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO teams (id, team_login_id, team_name, password_hash, status, created_at, updated_at)
                VALUES (?::uuid, ?, ?, ?, ?, now(), now())
                """, id, uniqueLogin, name, "$2a$10$integrationtestdummyhash", status);
        return id;
    }

    private UUID insertRound(UUID competitionId, Short roundNumber, String name) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO rounds (id, competition_id, round_number, round_name, duration_seconds, status,
                                    started_at, deadline_at, closed_at, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?, ?, 600, 'ROUND_CLOSED', now() - interval '60 minutes',
                        now() - interval '1 minute', now() - interval '1 minute', now(), now())
                """, id, competitionId, roundNumber, name);
        return id;
    }

    private void insertRoundParticipation(UUID roundId, UUID teamId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO round_participation (id, round_id, team_id, eligibility_status, created_at, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, 'ELIGIBLE', now(), now())
                """, id, roundId, teamId);
    }

    private void insertRoundScore(UUID roundId, UUID teamId, Integer totalPoints,
                                  Integer correctAnswers, Integer submittedAnswers) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO round_scores (id, round_id, team_id, total_points, correct_answers,
                                          submitted_answers, updated_at)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, ?, now())
                """, id, roundId, teamId, totalPoints, correctAnswers, submittedAnswers);
    }
}
