package com.mathverse.team;

import com.mathverse.common.CompetitionNotAvailableException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.round.RoundParticipationRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * Resolves which competition an authenticated team may read, and verifies the
 * team itself. Teams carry no {@code competition_id}; the current competition is
 * the most recently created one. This keeps teams in the active competition
 * after a previous competition is completed and a fresh one is initialized.
 * Teams proven to belong only to other active competitions are rejected;
 * nothing about other teams or competitions is exposed.
 */
@Service
public class TeamCompetitionResolver {

    private final TeamRepository teamRepository;
    private final CompetitionRepository competitionRepository;
    private final RoundParticipationRepository roundParticipationRepository;

    public TeamCompetitionResolver(
            TeamRepository teamRepository,
            CompetitionRepository competitionRepository,
            RoundParticipationRepository roundParticipationRepository
    ) {
        this.teamRepository = teamRepository;
        this.competitionRepository = competitionRepository;
        this.roundParticipationRepository = roundParticipationRepository;
    }

    /** Team identity always comes from the authenticated principal; it must name an ACTIVE team. */
    public Team requireActiveTeam(UUID teamId) {
        if (teamId == null) {
            throw new InvalidRequestException("teamId is required");
        }
        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("Team not found: " + teamId));
        if (team.getStatus() != TeamStatus.ACTIVE) {
            throw new ForbiddenOperationException("Only active teams may access competition data");
        }
        return team;
    }

    /**
     * Current competition for this team: the most recently created competition.
     * Historical completed competitions remain intact but are no longer current.
     */
    public Competition resolveCurrentCompetition(UUID teamId) {
        return competitionRepository.findFirstByOrderByCreatedAtDesc()
                .orElseThrow(() -> new CompetitionNotAvailableException("No competition configured"));
    }

    /**
     * Target competition for a team read. An explicitly requested competition
     * must match the team's proven competition membership. A team whose only
     * participation is in completed competitions may access the current
     * (latest) competition so it can join the fresh competition.
     */
    public Competition resolveCompetition(UUID teamId, UUID requestedCompetitionId) {
        Competition competition;
        if (requestedCompetitionId == null) {
            competition = resolveCurrentCompetition(teamId);
        } else {
            competition = competitionRepository.findById(requestedCompetitionId)
                    .orElseThrow(() -> new CompetitionNotAvailableException("Competition not found: " + requestedCompetitionId));
        }

        UUID competitionId = competition.getId();
        List<UUID> teamCompetitionIds = teamCompetitionIds(teamId);
        if (!teamCompetitionIds.isEmpty() && !teamCompetitionIds.contains(competitionId)) {
            if (!isCurrentCompetition(competitionId) || !allTeamCompetitionsCompleted(teamCompetitionIds)) {
                // If the team's own competition(s) were deleted, treat as unavailable.
                if (hasDeletedTeamCompetition(teamCompetitionIds)) {
                    throw new CompetitionNotAvailableException("Team competition is no longer available");
                }
                throw new ForbiddenOperationException("Team is not in the correct competition");
            }
        }
        return competition;
    }

    private boolean isCurrentCompetition(UUID competitionId) {
        return competitionRepository.findFirstByOrderByCreatedAtDesc()
                .map(current -> competitionId.equals(current.getId()))
                .orElse(false);
    }

    private boolean allTeamCompetitionsCompleted(List<UUID> teamCompetitionIds) {
        for (UUID id : teamCompetitionIds) {
            Competition competition = competitionRepository.findById(id).orElse(null);
            if (competition == null
                    || (competition.getStatus() != CompetitionStatus.COMPLETED
                    && competition.getStatus() != CompetitionStatus.ARCHIVED)) {
                return false;
            }
        }
        return true;
    }

    private boolean hasDeletedTeamCompetition(List<UUID> teamCompetitionIds) {
        boolean anyDeleted = false;
        boolean anyValidPresent = false;
        for (UUID id : teamCompetitionIds) {
            Competition competition = competitionRepository.findById(id).orElse(null);
            if (competition == null) {
                anyDeleted = true;
            } else {
                anyValidPresent = true;
            }
        }
        return anyDeleted && !anyValidPresent;
    }

    private List<UUID> teamCompetitionIds(UUID teamId) {
        if (teamId == null) {
            return List.of();
        }
        List<UUID> ids = roundParticipationRepository.findCompetitionIdsByTeamId(teamId);
        return ids == null ? List.of() : ids;
    }
}
