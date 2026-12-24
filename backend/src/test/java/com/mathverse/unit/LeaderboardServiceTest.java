package com.mathverse.unit;

import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.competition.Competition;
import com.mathverse.leaderboard.LeaderboardEntry;
import com.mathverse.leaderboard.LeaderboardService;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamCompetitionResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link LeaderboardService} ranking logic.
 * <p>
 * Verified behavior: cumulative points descending, equal points receive equal
 * rank (competition ranking 1, 2, 2, 4), no secondary tie-breaker, teams ranked
 * from persisted score data only. Results are scoped to a single competition.
 */
@ExtendWith(MockitoExtension.class)
class LeaderboardServiceTest {

    @Mock
    private RoundScoreRepository roundScoreRepository;

    @Mock
    private TeamCompetitionResolver teamCompetitionResolver;

    @InjectMocks
    private LeaderboardService leaderboardService;

    private final UUID competitionId = UUID.randomUUID();

    // ------------------------------------------------------------------ helpers

    private static Object[] row(UUID teamId, String teamName, long cumulativePoints) {
        return new Object[] { teamId, teamName, cumulativePoints };
    }

    private static List<Object[]> rows(Object[]... items) {
        List<Object[]> list = new ArrayList<>(items.length);
        for (Object[] item : items) {
            list.add(item);
        }
        return list;
    }

    // ------------------------------------------------------------------ tests

    @Test
    void getLeaderboard_preservesRepositoryOrder() {
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        UUID teamC = UUID.randomUUID();

        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(rows(
                        row(teamA, "Team A", 1000),
                        row(teamB, "Team B", 900),
                        row(teamC, "Team C", 800)
                ));

        List<LeaderboardEntry> result = leaderboardService.getLeaderboard(competitionId);

        assertThat(result).extracting(LeaderboardEntry::teamId)
                .containsExactly(teamA, teamB, teamC);
        assertThat(result).extracting(LeaderboardEntry::cumulativePoints)
                .containsExactly(1000, 900, 800);
    }

    @Test
    void getLeaderboard_equalPointsReceiveEqualRank() {
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        UUID teamC = UUID.randomUUID();
        UUID teamD = UUID.randomUUID();

        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(rows(
                        row(teamA, "Team A", 1000),
                        row(teamB, "Team B", 900),
                        row(teamC, "Team C", 900),
                        row(teamD, "Team D", 800)
                ));

        List<LeaderboardEntry> result = leaderboardService.getLeaderboard(competitionId);

        assertThat(result).extracting(LeaderboardEntry::rank)
                .containsExactly(1, 2, 2, 4);
        assertThat(result).extracting(LeaderboardEntry::cumulativePoints)
                .containsExactly(1000, 900, 900, 800);
    }

    @Test
    void getLeaderboard_allTeamsZeroPoints_shareFirstRank() {
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();

        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(rows(
                        row(teamA, "Team A", 0),
                        row(teamB, "Team B", 0)
                ));

        List<LeaderboardEntry> result = leaderboardService.getLeaderboard(competitionId);

        assertThat(result).extracting(LeaderboardEntry::rank).containsExactly(1, 1);
        assertThat(result).extracting(LeaderboardEntry::cumulativePoints).containsExactly(0, 0);
    }

    @Test
    void getLeaderboard_noScores_returnsEmpty() {
        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId)).thenReturn(List.of());

        assertThat(leaderboardService.getLeaderboard(competitionId)).isEmpty();
    }

    @Test
    void getLeaderboard_returnsPublicDataOnly() {
        UUID teamId = UUID.randomUUID();

        when(roundScoreRepository.findCumulativePointsByActiveTeams(competitionId))
                .thenReturn(rows(row(teamId, "Alpha Team", 1350)));

        List<LeaderboardEntry> result = leaderboardService.getLeaderboard(competitionId);

        assertThat(result).hasSize(1);
        LeaderboardEntry entry = result.get(0);
        assertThat(entry.teamId()).isEqualTo(teamId);
        assertThat(entry.teamName()).isEqualTo("Alpha Team");
        assertThat(entry.cumulativePoints()).isEqualTo(1350);
        assertThat(entry.rank()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ team-facing + discovery

    @Test
    void getLeaderboardForTeam_requiresActiveTeam_andResolvesCurrentCompetition_whenCompetitionIdNull() {
        UUID authenticatedTeamId = UUID.randomUUID();
        UUID discoveredCompetitionId = UUID.randomUUID();

        Team team = org.springframework.beans.BeanUtils.instantiateClass(Team.class);
        Competition competition = org.springframework.beans.BeanUtils.instantiateClass(Competition.class);
        org.springframework.test.util.ReflectionTestUtils.setField(competition, "id", discoveredCompetitionId);

        when(teamCompetitionResolver.requireActiveTeam(authenticatedTeamId)).thenReturn(team);
        when(teamCompetitionResolver.resolveCompetition(authenticatedTeamId, null)).thenReturn(competition);
        when(roundScoreRepository.findCumulativePointsByActiveTeams(discoveredCompetitionId))
                .thenReturn(rows(
                        row(UUID.randomUUID(), "Team A", 1000),
                        row(UUID.randomUUID(), "Team B", 1000),
                        row(UUID.randomUUID(), "Team C", 800)));

        List<LeaderboardEntry> result = leaderboardService.getLeaderboardForTeam(authenticatedTeamId, null);

        assertThat(result).extracting(LeaderboardEntry::rank).containsExactly(1, 1, 3);
        assertThat(result).extracting(LeaderboardEntry::cumulativePoints).containsExactly(1000, 1000, 800);
    }

    @Test
    void getLeaderboardForTeam_explicitCompetitionId_isPassedThroughAfterCorrectCompetitionCheck() {
        UUID authenticatedTeamId = UUID.randomUUID();
        UUID requestedCompetitionId = UUID.randomUUID();

        Team team = org.springframework.beans.BeanUtils.instantiateClass(Team.class);
        Competition competition = org.springframework.beans.BeanUtils.instantiateClass(Competition.class);
        org.springframework.test.util.ReflectionTestUtils.setField(competition, "id", requestedCompetitionId);

        when(teamCompetitionResolver.requireActiveTeam(authenticatedTeamId)).thenReturn(team);
        when(teamCompetitionResolver.resolveCompetition(authenticatedTeamId, requestedCompetitionId))
                .thenReturn(competition);
        when(roundScoreRepository.findCumulativePointsByActiveTeams(requestedCompetitionId)).thenReturn(List.of());

        assertThat(leaderboardService.getLeaderboardForTeam(authenticatedTeamId, requestedCompetitionId)).isEmpty();
    }

    @Test
    void getLeaderboardForTeam_wrongCompetition_rejected() {
        UUID authenticatedTeamId = UUID.randomUUID();
        UUID wrongCompetitionId = UUID.randomUUID();

        Team team = org.springframework.beans.BeanUtils.instantiateClass(Team.class);
        when(teamCompetitionResolver.requireActiveTeam(authenticatedTeamId)).thenReturn(team);
        org.mockito.Mockito.doThrow(new ForbiddenOperationException("Team is not in the correct competition"))
                .when(teamCompetitionResolver).resolveCompetition(authenticatedTeamId, wrongCompetitionId);

        assertThatThrownBy(() -> leaderboardService.getLeaderboardForTeam(authenticatedTeamId, wrongCompetitionId))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void getLeaderboardForTeam_inactiveTeam_rejected() {
        UUID inactiveTeamId = UUID.randomUUID();
        org.mockito.Mockito.doThrow(new ForbiddenOperationException("Only active teams may access competition data"))
                .when(teamCompetitionResolver).requireActiveTeam(inactiveTeamId);

        assertThatThrownBy(() -> leaderboardService.getLeaderboardForTeam(inactiveTeamId, null))
                .isInstanceOf(ForbiddenOperationException.class);
    }
}


