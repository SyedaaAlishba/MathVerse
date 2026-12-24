package com.mathverse.leaderboard;

import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.round.Round;
import com.mathverse.team.TeamDashboardService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Admin view over the existing competition leaderboard.
 *
 * <p>Ranking, ordering, equal-rank handling, active-team filtering, score
 * aggregation, and Super Over exclusion are delegated unchanged to
 * {@link LeaderboardService#getLeaderboard(UUID)}. Qualification is read from
 * existing verified qualification records; it is neither recalculated nor used
 * as a leaderboard tie-breaker.</p>
 */
@Service
public class AdminLeaderboardService {

    public static final String QUALIFICATION_STATUS_QUALIFIED = TeamDashboardService.QUALIFICATION_STATUS_QUALIFIED;
    public static final String QUALIFICATION_STATUS_ELIMINATED = TeamDashboardService.QUALIFICATION_STATUS_ELIMINATED;
    public static final String QUALIFICATION_STATUS_NOT_APPLICABLE = TeamDashboardService.QUALIFICATION_STATUS_NOT_APPLICABLE;

    private final LeaderboardService leaderboardService;
    private final CompetitionRepository competitionRepository;
    private final QualificationRepository qualificationRepository;

    public AdminLeaderboardService(
            LeaderboardService leaderboardService,
            CompetitionRepository competitionRepository,
            QualificationRepository qualificationRepository
    ) {
        this.leaderboardService = leaderboardService;
        this.competitionRepository = competitionRepository;
        this.qualificationRepository = qualificationRepository;
    }

    /**
     * @param requestedCompetitionId competition to inspect; {@code null} selects
     *                               the current (oldest-created) competition.
     */
    @Transactional(readOnly = true)
    public List<AdminLeaderboardEntry> getAdminLeaderboard(UUID requestedCompetitionId) {
        UUID competitionId = resolveCompetitionId(requestedCompetitionId);
        List<LeaderboardEntry> ranked = leaderboardService.getLeaderboard(competitionId);
        Map<UUID, Qualification> latestQualificationByTeam = latestQualificationByTeam(competitionId);

        return ranked.stream()
                .map(entry -> toAdminEntry(entry, latestQualificationByTeam.get(entry.teamId())))
                .toList();
    }

    private UUID resolveCompetitionId(UUID requestedCompetitionId) {
        if (requestedCompetitionId != null) {
            Competition competition = competitionRepository.findById(requestedCompetitionId)
                    .orElseThrow(() -> new ResourceNotFoundException("Competition not found"));
            return competition.getId();
        }
        Competition competition = competitionRepository.findFirstByOrderByCreatedAtDesc()
                .orElseThrow(() -> new ResourceNotFoundException("Competition not found"));
        return competition.getId();
    }

    private Map<UUID, Qualification> latestQualificationByTeam(UUID competitionId) {
        Map<UUID, Qualification> latest = new HashMap<>();
        for (Qualification qualification : qualificationRepository.findAll()) {
            if (qualification == null || qualification.getTeam() == null || qualification.getTeam().getId() == null) {
                continue;
            }
            Round round = qualification.getRound();
            if (round == null || round.getCompetition() == null || round.getCompetition().getId() == null) {
                continue;
            }
            if (!competitionId.equals(round.getCompetition().getId())) {
                continue;
            }

            UUID teamId = qualification.getTeam().getId();
            Qualification previous = latest.get(teamId);
            if (previous == null || roundNumber(qualification) > roundNumber(previous)) {
                latest.put(teamId, qualification);
            }
        }
        return latest;
    }

    private static int roundNumber(Qualification qualification) {
        Round round = qualification.getRound();
        Short roundNumber = round == null ? null : round.getRoundNumber();
        return roundNumber == null ? 0 : roundNumber;
    }

    private static AdminLeaderboardEntry toAdminEntry(LeaderboardEntry entry, Qualification qualification) {
        String qualificationStatus = QUALIFICATION_STATUS_NOT_APPLICABLE;
        Integer qualificationThreshold = null;
        if (qualification != null) {
            qualificationStatus = Boolean.TRUE.equals(qualification.getQualified())
                    ? QUALIFICATION_STATUS_QUALIFIED
                    : QUALIFICATION_STATUS_ELIMINATED;
            qualificationThreshold = qualification.getRequiredPoints();
        }
        return new AdminLeaderboardEntry(
                entry.teamId(),
                entry.teamName(),
                entry.cumulativePoints(),
                entry.rank(),
                qualificationStatus,
                qualificationThreshold,
                entry.superOverWinner()
        );
    }
}
