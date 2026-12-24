package com.mathverse.team;

import com.mathverse.common.CompetitionNotAvailableException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.round.RoundParticipationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/** Focused tests for ACTIVE-team + correct-competition enforcement. */
@ExtendWith(MockitoExtension.class)
class TeamCompetitionResolverTest {

    @Mock private TeamRepository teamRepository;
    @Mock private CompetitionRepository competitionRepository;
    @Mock private RoundParticipationRepository roundParticipationRepository;

    @InjectMocks private TeamCompetitionResolver resolver;

    private UUID teamId;
    private UUID competitionId;

    @BeforeEach
    void setUp() {
        teamId = UUID.randomUUID();
        competitionId = UUID.randomUUID();
    }

    @Test
    void requireActiveTeam_activeTeam_returnsTeam() {
        Team team = team(teamId, TeamStatus.ACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));

        assertThat(resolver.requireActiveTeam(teamId)).isSameAs(team);
    }

    @Test
    void requireActiveTeam_inactiveTeam_throwsForbidden() {
        Team team = team(teamId, TeamStatus.INACTIVE);
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(team));

        assertThatThrownBy(() -> resolver.requireActiveTeam(teamId))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void requireActiveTeam_unknownTeam_throwsNotFound() {
        when(teamRepository.findById(teamId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.requireActiveTeam(teamId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void resolveCompetition_noExplicit_teamLinkedToCompletedCompetition_returnsLatestCompetition() {
        UUID previousId = UUID.randomUUID();
        UUID latestId = UUID.randomUUID();
        Competition previous = competition(previousId, CompetitionStatus.COMPLETED);
        Competition latest = competition(latestId, CompetitionStatus.ACTIVE);
        when(roundParticipationRepository.findCompetitionIdsByTeamId(teamId))
                .thenReturn(List.of(previousId));
        when(competitionRepository.findFirstByOrderByCreatedAtDesc()).thenReturn(Optional.of(latest));
        when(competitionRepository.findById(previousId)).thenReturn(Optional.of(previous));

        assertThat(resolver.resolveCompetition(teamId, null)).isSameAs(latest);
    }

    @Test
    void resolveCompetition_noExplicit_unlinkedTeam_returnsLatestConfiguredCompetition() {
        Competition competition = competition(competitionId, CompetitionStatus.NOT_STARTED);
        when(roundParticipationRepository.findCompetitionIdsByTeamId(teamId)).thenReturn(List.of());
        when(competitionRepository.findFirstByOrderByCreatedAtDesc()).thenReturn(Optional.of(competition));

        assertThat(resolver.resolveCompetition(teamId, null)).isSameAs(competition);
    }

    @Test
    void resolveCompetition_explicitMatchingCompetition_allowed() {
        Competition competition = competition(competitionId, CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(competitionId)).thenReturn(Optional.of(competition));
        when(roundParticipationRepository.findCompetitionIdsByTeamId(teamId))
                .thenReturn(List.of(competitionId));

        assertThat(resolver.resolveCompetition(teamId, competitionId)).isSameAs(competition);
    }

    @Test
    void resolveCompetition_explicitWrongCompetition_rejected() {
        // The team's only proven competition was deleted (no longer in the database), so
        // the deleted-competition rule applies: the competition is unavailable and the
        // team session must not keep pointing at it.
        UUID wrongCompetitionId = UUID.randomUUID();
        UUID otherCompetitionId = UUID.randomUUID();
        Competition wrong = competition(wrongCompetitionId, CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(wrongCompetitionId)).thenReturn(Optional.of(wrong));
        when(roundParticipationRepository.findCompetitionIdsByTeamId(teamId))
                .thenReturn(List.of(otherCompetitionId));

        assertThatThrownBy(() -> resolver.resolveCompetition(teamId, wrongCompetitionId))
                .isInstanceOf(CompetitionNotAvailableException.class)
                .hasMessage("Team competition is no longer available");
    }

    @Test
    void resolveCompetition_explicitExistingNonCurrentCompetition_throwsForbidden() {
        // The team's proven competition still exists, so the team is simply not in the
        // requested competition: ForbiddenOperationException (security boundary intact),
        // not CompetitionNotAvailableException.
        UUID otherCompetitionId = UUID.randomUUID();
        UUID wrongCompetitionId = UUID.randomUUID();
        Competition other = competition(otherCompetitionId, CompetitionStatus.ACTIVE);
        Competition wrong = competition(wrongCompetitionId, CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(otherCompetitionId)).thenReturn(Optional.of(other));
        when(competitionRepository.findById(wrongCompetitionId)).thenReturn(Optional.of(wrong));
        when(roundParticipationRepository.findCompetitionIdsByTeamId(teamId))
                .thenReturn(List.of(otherCompetitionId));
        when(competitionRepository.findFirstByOrderByCreatedAtDesc()).thenReturn(Optional.of(other));

        assertThatThrownBy(() -> resolver.resolveCompetition(teamId, wrongCompetitionId))
                .isInstanceOf(ForbiddenOperationException.class);
    }

    @Test
    void resolveCompetition_explicitLatestCompetition_allowedWhenOnlyPreviousCompetitionsAreCompleted() {
        UUID previousId = UUID.randomUUID();
        UUID latestId = UUID.randomUUID();
        Competition previous = competition(previousId, CompetitionStatus.COMPLETED);
        Competition latest = competition(latestId, CompetitionStatus.NOT_STARTED);
        when(competitionRepository.findById(latestId)).thenReturn(Optional.of(latest));
        when(roundParticipationRepository.findCompetitionIdsByTeamId(teamId))
                .thenReturn(List.of(previousId));
        when(competitionRepository.findFirstByOrderByCreatedAtDesc()).thenReturn(Optional.of(latest));
        when(competitionRepository.findById(previousId)).thenReturn(Optional.of(previous));

        assertThat(resolver.resolveCompetition(teamId, latestId)).isSameAs(latest);
    }

    @Test
    void resolveCompetition_explicitCompetition_unlinkedTeam_usesRequestedWhenNoOtherCompetitionProven() {
        // An unlinked team requesting a *specific* competition uses that competition;
        // only teams proven to belong to other competitions are rejected.
        UUID requested = UUID.randomUUID();
        Competition competition = competition(requested, CompetitionStatus.ACTIVE);
        when(competitionRepository.findById(requested)).thenReturn(Optional.of(competition));
        when(roundParticipationRepository.findCompetitionIdsByTeamId(teamId)).thenReturn(List.of());

        assertThat(resolver.resolveCompetition(teamId, requested)).isSameAs(competition);
    }

    private static Team team(UUID id, TeamStatus status) {
        Team team = org.springframework.beans.BeanUtils.instantiateClass(Team.class);
        ReflectionTestUtils.setField(team, "id", id);
        team.setStatus(status);
        return team;
    }

    private static Competition competition(UUID id, CompetitionStatus status) {
        Competition competition = org.springframework.beans.BeanUtils.instantiateClass(Competition.class);
        ReflectionTestUtils.setField(competition, "id", id);
        competition.setStatus(status);
        return competition;
    }
}
