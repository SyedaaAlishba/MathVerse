package com.mathverse.leaderboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.mathverse.competition.Competition;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.superover.TieBreakStatus;
import com.mathverse.team.Team;
import com.mathverse.team.TeamCompetitionResolver;

/**
 * Unit tests for {@link LeaderboardService}. No Spring context or database is
 * required: the service is instantiated directly and its collaborators are
 * mocked.
 */
class LeaderboardServiceTest {

    private static Object[] scoreRow(UUID teamId, String teamName, long cumulativePoints) {
        return new Object[] { teamId, teamName, cumulativePoints };
    }

    @Test
    void completedSuperOverWinnerIsFirstRowWithRankAndScorePreserved() {
        UUID competitionId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID bravo = UUID.randomUUID(); // Super Over winner: 800 pts, rank 2
        UUID charlie = UUID.randomUUID();

        RoundScoreRepository roundScoreRepository = mock(RoundScoreRepository.class);
        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(List.of(
                        scoreRow(alpha, "Alpha", 1200L),
                        scoreRow(bravo, "Bravo", 800L),
                        scoreRow(charlie, "Charlie", 800L)
                ));

        Team winnerTeam = mock(Team.class);
        when(winnerTeam.getId()).thenReturn(bravo);

        TieBreak tieBreak = mock(TieBreak.class);
        when(tieBreak.getStatus()).thenReturn(TieBreakStatus.COMPLETED);
        when(tieBreak.getWinnerTeam()).thenReturn(winnerTeam);

        TieBreakRepository tieBreakRepository = mock(TieBreakRepository.class);
        when(tieBreakRepository.findByCompetitionId(competitionId)).thenReturn(List.of(tieBreak));

        LeaderboardService service = new LeaderboardService(
                roundScoreRepository, null, null, tieBreakRepository, null);

        List<LeaderboardEntry> entries = service.getLeaderboard(competitionId);

        assertThat(entries).hasSize(3);
        // Winner is the first displayed row
        assertThat(entries.get(0).teamId()).isEqualTo(bravo);
        assertThat(entries.get(0).superOverWinner()).isTrue();
        // Rank and score are preserved unchanged (no extra points, no re-ranking)
        assertThat(entries.get(0).rank()).isEqualTo(2);
        assertThat(entries.get(0).cumulativePoints()).isEqualTo(800);
        // Remaining teams keep their existing relative order
        assertThat(entries.get(1).teamId()).isEqualTo(alpha);
        assertThat(entries.get(2).teamId()).isEqualTo(charlie);
        assertThat(entries.get(1).superOverWinner()).isFalse();
        assertThat(entries.get(2).superOverWinner()).isFalse();
    }

    @Test
    void completedSuperOverWinnerAlreadyFirstStaysFirstAndGetsBadge() {
        UUID competitionId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID(); // Super Over winner already top by score: 1200 pts, rank 1
        UUID bravo = UUID.randomUUID();

        RoundScoreRepository roundScoreRepository = mock(RoundScoreRepository.class);
        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(List.of(
                        scoreRow(alpha, "Alpha", 1200L),
                        scoreRow(bravo, "Bravo", 800L)
                ));

        Team winnerTeam = mock(Team.class);
        when(winnerTeam.getId()).thenReturn(alpha);

        TieBreak tieBreak = mock(TieBreak.class);
        when(tieBreak.getStatus()).thenReturn(TieBreakStatus.COMPLETED);
        when(tieBreak.getWinnerTeam()).thenReturn(winnerTeam);

        TieBreakRepository tieBreakRepository = mock(TieBreakRepository.class);
        when(tieBreakRepository.findByCompetitionId(competitionId)).thenReturn(List.of(tieBreak));

        LeaderboardService service = new LeaderboardService(
                roundScoreRepository, null, null, tieBreakRepository, null);

        List<LeaderboardEntry> entries = service.getLeaderboard(competitionId);

        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).teamId()).isEqualTo(alpha);
        assertThat(entries.get(0).superOverWinner()).isTrue();
        assertThat(entries.get(0).rank()).isEqualTo(1);
        assertThat(entries.get(0).cumulativePoints()).isEqualTo(1200);
        assertThat(entries.get(1).teamId()).isEqualTo(bravo);
        assertThat(entries.get(1).superOverWinner()).isFalse();
    }

    @Test
    void activeSuperOverIsNotReorderedAndNoBadge() {
        verifyNoReorderOrBadge(TieBreakStatus.ACTIVE);
    }

    @Test
    void pausedSuperOverIsNotReorderedAndNoBadge() {
        verifyNoReorderOrBadge(TieBreakStatus.PAUSED);
    }

    @Test
    void unresolvedSuperOverWithNoWinnerIsNotReorderedAndNoBadge() {
        UUID competitionId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID bravo = UUID.randomUUID();

        RoundScoreRepository roundScoreRepository = mock(RoundScoreRepository.class);
        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(List.of(
                        scoreRow(alpha, "Alpha", 1200L),
                        scoreRow(bravo, "Bravo", 800L)
                ));

        TieBreak tieBreak = mock(TieBreak.class);
        when(tieBreak.getStatus()).thenReturn(TieBreakStatus.UNRESOLVED);
        when(tieBreak.getWinnerTeam()).thenReturn(null);

        TieBreakRepository tieBreakRepository = mock(TieBreakRepository.class);
        when(tieBreakRepository.findByCompetitionId(competitionId)).thenReturn(List.of(tieBreak));

        LeaderboardService service = new LeaderboardService(
                roundScoreRepository, null, null, tieBreakRepository, null);

        List<LeaderboardEntry> entries = service.getLeaderboard(competitionId);

        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).teamId()).isEqualTo(alpha); // score order unchanged
        assertThat(entries.get(1).teamId()).isEqualTo(bravo);
        assertThat(entries.get(0).superOverWinner()).isFalse();
        assertThat(entries.get(1).superOverWinner()).isFalse();
        assertThat(entries.get(0).rank()).isEqualTo(1);
        assertThat(entries.get(1).rank()).isEqualTo(2);
    }

    private static void verifyNoReorderOrBadge(TieBreakStatus status) {
        UUID competitionId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID bravo = UUID.randomUUID();

        RoundScoreRepository roundScoreRepository = mock(RoundScoreRepository.class);
        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(List.of(
                        scoreRow(alpha, "Alpha", 1200L),
                        scoreRow(bravo, "Bravo", 800L)
                ));

        Team winnerTeam = mock(Team.class);
        when(winnerTeam.getId()).thenReturn(bravo);

        TieBreak tieBreak = mock(TieBreak.class);
        when(tieBreak.getStatus()).thenReturn(status);
        when(tieBreak.getWinnerTeam()).thenReturn(winnerTeam);

        TieBreakRepository tieBreakRepository = mock(TieBreakRepository.class);
        when(tieBreakRepository.findByCompetitionId(competitionId)).thenReturn(List.of(tieBreak));

        LeaderboardService service = new LeaderboardService(
                roundScoreRepository, null, null, tieBreakRepository, null);

        List<LeaderboardEntry> entries = service.getLeaderboard(competitionId);

        assertThat(entries).hasSize(2);
        // Score-descending order unchanged: no promotion
        assertThat(entries.get(0).teamId()).isEqualTo(alpha);
        assertThat(entries.get(1).teamId()).isEqualTo(bravo);
        // No badge for non-COMPLETED states
        assertThat(entries.get(0).superOverWinner()).isFalse();
        assertThat(entries.get(1).superOverWinner()).isFalse();
        // Ranks unchanged
        assertThat(entries.get(0).rank()).isEqualTo(1);
        assertThat(entries.get(1).rank()).isEqualTo(2);
    }

    @Test
    void completedSuperOverWithWinnerNotInLeaderboardDoesNotCrash() {
        UUID competitionId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID absentWinner = UUID.randomUUID(); // not an active team in the leaderboard

        RoundScoreRepository roundScoreRepository = mock(RoundScoreRepository.class);
        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(List.of(
                        scoreRow(alpha, "Alpha", 1200L),
                        scoreRow(UUID.randomUUID(), "Other", 500L)
                ));

        Team winnerTeam = mock(Team.class);
        when(winnerTeam.getId()).thenReturn(absentWinner);

        TieBreak tieBreak = mock(TieBreak.class);
        when(tieBreak.getStatus()).thenReturn(TieBreakStatus.COMPLETED);
        when(tieBreak.getWinnerTeam()).thenReturn(winnerTeam);

        TieBreakRepository tieBreakRepository = mock(TieBreakRepository.class);
        when(tieBreakRepository.findByCompetitionId(competitionId)).thenReturn(List.of(tieBreak));

        LeaderboardService service = new LeaderboardService(
                roundScoreRepository, null, null, tieBreakRepository, null);

        List<LeaderboardEntry> entries = service.getLeaderboard(competitionId);

        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).teamId()).isEqualTo(alpha);
        assertThat(entries.get(0).superOverWinner()).isFalse();
        assertThat(entries.get(0).rank()).isEqualTo(1);
    }

    @Test
    void teamFacingLeaderboardMarksCompletedSuperOverWinnerWithBadge() {
        UUID competitionId = UUID.randomUUID();
        UUID alpha = UUID.randomUUID();
        UUID bravo = UUID.randomUUID(); // Super Over winner: 800 pts, rank 2

        RoundScoreRepository roundScoreRepository = mock(RoundScoreRepository.class);
        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(List.of(
                        scoreRow(alpha, "Alpha", 1200L),
                        scoreRow(bravo, "Bravo", 800L)
                ));

        TeamCompetitionResolver resolver = mock(TeamCompetitionResolver.class);
        Team requestingTeam = mock(Team.class);
        when(resolver.requireActiveTeam(alpha)).thenReturn(requestingTeam);
        Competition competition = mock(Competition.class);
        when(competition.getId()).thenReturn(competitionId);
        when(resolver.resolveCompetition(alpha, competitionId)).thenReturn(competition);

        Team winnerTeam = mock(Team.class);
        when(winnerTeam.getId()).thenReturn(bravo);

        TieBreak tieBreak = mock(TieBreak.class);
        when(tieBreak.getStatus()).thenReturn(TieBreakStatus.COMPLETED);
        when(tieBreak.getWinnerTeam()).thenReturn(winnerTeam);

        TieBreakRepository tieBreakRepository = mock(TieBreakRepository.class);
        when(tieBreakRepository.findByCompetitionId(competitionId)).thenReturn(List.of(tieBreak));

        LeaderboardService service = new LeaderboardService(
                roundScoreRepository, resolver, null, tieBreakRepository, null);

        List<LeaderboardEntry> entries = service.getLeaderboardForTeam(alpha, competitionId);

        assertThat(entries).hasSize(2);
        // Winner promoted to first displayed row, badge set, rank/score preserved
        assertThat(entries.get(0).teamId()).isEqualTo(bravo);
        assertThat(entries.get(0).superOverWinner()).isTrue();
        assertThat(entries.get(0).rank()).isEqualTo(2);
        assertThat(entries.get(0).cumulativePoints()).isEqualTo(800);
        // Non-winner rows have no badge
        assertThat(entries.get(1).teamId()).isEqualTo(alpha);
        assertThat(entries.get(1).superOverWinner()).isFalse();
    }
}
