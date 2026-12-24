package com.mathverse.unit;

import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.leaderboard.AdminLeaderboardEntry;
import com.mathverse.leaderboard.AdminLeaderboardService;
import com.mathverse.leaderboard.LeaderboardEntry;
import com.mathverse.leaderboard.LeaderboardService;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.round.Round;
import com.mathverse.team.Team;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminLeaderboardServiceTest {

    @Mock private LeaderboardService leaderboardService;
    @Mock private CompetitionRepository competitionRepository;
    @Mock private QualificationRepository qualificationRepository;

    private AdminLeaderboardService service;
    private Competition competition;
    private UUID competitionId;

    @BeforeEach
    void setUp() {
        service = new AdminLeaderboardService(leaderboardService, competitionRepository, qualificationRepository);
        competitionId = UUID.randomUUID();
        competition = org.springframework.beans.BeanUtils.instantiateClass(Competition.class);
        ReflectionTestUtils.setField(competition, "id", competitionId);
    }

    @Test
    void adminLeaderboardPreservesRankScoreOrderingEqualRanksAndSuperOverIsolationFromExistingLeaderboard() {
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        UUID teamC = UUID.randomUUID();
        UUID teamD = UUID.randomUUID();
        when(competitionRepository.findFirstByOrderByCreatedAtDesc()).thenReturn(Optional.of(competition));
        when(leaderboardService.getLeaderboard(competitionId)).thenReturn(List.of(
                new LeaderboardEntry(teamA, "Team A", 1500, 1),
                new LeaderboardEntry(teamB, "Team B", 900, 2),
                new LeaderboardEntry(teamC, "Team C", 900, 2),
                new LeaderboardEntry(teamD, "Team D", 800, 4)
        ));
        when(qualificationRepository.findAll()).thenReturn(List.of());

        List<AdminLeaderboardEntry> result = service.getAdminLeaderboard(null);

        assertThat(result).extracting(AdminLeaderboardEntry::teamId)
                .containsExactly(teamA, teamB, teamC, teamD);
        assertThat(result).extracting(AdminLeaderboardEntry::cumulativePoints)
                .containsExactly(1500, 900, 900, 800);
        assertThat(result).extracting(AdminLeaderboardEntry::rank)
                .containsExactly(1, 2, 2, 4);
        assertThat(result).extracting(AdminLeaderboardEntry::qualificationStatus)
                .containsOnly(AdminLeaderboardService.QUALIFICATION_STATUS_NOT_APPLICABLE);
        verify(leaderboardService).getLeaderboard(competitionId); // no duplicate scoring / ranking / Super Over path
    }

    @Test
    void adminLeaderboardReadsOnlyThisCompetitionsPersistedQualificationAndUsesLatestQualifyingRound() {
        UUID teamId = UUID.randomUUID();
        UUID otherTeamId = UUID.randomUUID();
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));
        when(leaderboardService.getLeaderboard(competitionId)).thenReturn(List.of(
                new LeaderboardEntry(teamId, "Team A", 2500, 1),
                new LeaderboardEntry(otherTeamId, "Team B", 2400, 2)
        ));

        Qualification eliminatedRoundOne = qualification(competitionId, teamId, 1, false, 810);
        Qualification qualifiedRoundThree = qualification(competitionId, teamId, 3, true, 2430);
        Qualification otherTeamQualified = qualification(competitionId, otherTeamId, 3, true, 2430);
        Qualification unrelatedCompetition = qualification(UUID.randomUUID(), otherTeamId, 3, true, 2430);
        // Simulate a later unrelated qualification for team A; it must not leak in.
        Qualification unrelatedTeamCompetition = qualification(UUID.randomUUID(), teamId, 3, false, 2430);
        when(qualificationRepository.findAll()).thenReturn(List.of(
                eliminatedRoundOne,
                qualifiedRoundThree,
                otherTeamQualified,
                unrelatedCompetition,
                unrelatedTeamCompetition
        ));
        // Build otherTeamQualified as ELIMINATED in this competition to verify exact persisted mapping.
        otherTeamQualified.setQualified(false);
        unrelatedCompetition.setQualified(true); // still ignored by competition scope
        unrelatedTeamCompetition.setQualified(false); // still ignored by competition scope

        List<AdminLeaderboardEntry> result = service.getAdminLeaderboard(competitionId);

        assertThat(result.get(0).qualificationStatus()).isEqualTo(AdminLeaderboardService.QUALIFICATION_STATUS_QUALIFIED);
        assertThat(result.get(0).qualificationThreshold()).isEqualTo(2430);
        assertThat(result.get(1).qualificationStatus()).isEqualTo(AdminLeaderboardService.QUALIFICATION_STATUS_ELIMINATED);
        assertThat(result.get(1).qualificationThreshold()).isEqualTo(2430);
    }

    private static Qualification qualification(UUID competitionId, UUID teamId, int roundNumber,
                                                boolean qualified, int requiredPoints) {
        Competition roundCompetition = org.springframework.beans.BeanUtils.instantiateClass(Competition.class);
        ReflectionTestUtils.setField(roundCompetition, "id", competitionId);

        Round round = org.springframework.beans.BeanUtils.instantiateClass(Round.class);
        round.setCompetition(roundCompetition);
        round.setRoundNumber((short) roundNumber);

        Team team = org.springframework.beans.BeanUtils.instantiateClass(Team.class);
        ReflectionTestUtils.setField(team, "id", teamId);

        Qualification qualification = org.springframework.beans.BeanUtils.instantiateClass(Qualification.class);
        qualification.setRound(round);
        qualification.setTeam(team);
        qualification.setQualified(qualified);
        qualification.setRequiredPoints(requiredPoints);
        return qualification;
    }
}
