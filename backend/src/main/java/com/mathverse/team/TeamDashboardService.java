package com.mathverse.team;

import com.mathverse.competition.Competition;
import com.mathverse.leaderboard.LeaderboardService;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.qualification.QualificationService;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Team-facing competition state, dashboard, results, and current-competition
 * discovery (API Specification v1.2 §6.3, §10.1; PRD §6.2).
 * <p>
 * Team identity always comes from the authenticated principal. Only ACTIVE
 * teams in the correct competition may read. Responses contain only the
 * calling team's permitted data and public leaderboard fields — never answer
 * keys, per-question correctness/points, internal scoring/verification
 * metadata, or other teams' private data. Scoring, qualification, ranking, and
 * rule decisions are computed server-side from persisted verified/published
 * state only.
 */
@Service
public class TeamDashboardService {

    public static final String QUALIFICATION_STATUS_QUALIFIED = "QUALIFIED";
    public static final String QUALIFICATION_STATUS_ELIMINATED = "ELIMINATED";
    public static final String QUALIFICATION_STATUS_NOT_APPLICABLE = "NOT_APPLICABLE";

    public static final String PARTICIPATION_NOT_PARTICIPATING = "NOT_PARTICIPATING";
    public static final String PARTICIPATION_ELIMINATED = "ELIMINATED";

    private final TeamCompetitionResolver teamCompetitionResolver;
    private final RoundRepository roundRepository;
    private final RoundParticipationRepository roundParticipationRepository;
    private final RoundScoreRepository roundScoreRepository;
    private final QualificationRepository qualificationRepository;
    private final LeaderboardService leaderboardService;

    public TeamDashboardService(
            TeamCompetitionResolver teamCompetitionResolver,
            RoundRepository roundRepository,
            RoundParticipationRepository roundParticipationRepository,
            RoundScoreRepository roundScoreRepository,
            QualificationRepository qualificationRepository,
            LeaderboardService leaderboardService
    ) {
        this.teamCompetitionResolver = teamCompetitionResolver;
        this.roundRepository = roundRepository;
        this.roundParticipationRepository = roundParticipationRepository;
        this.roundScoreRepository = roundScoreRepository;
        this.qualificationRepository = qualificationRepository;
        this.leaderboardService = leaderboardService;
    }

    // =====================================================================
    // GET /team/dashboard
    // =====================================================================

    @Transactional(readOnly = true)
    public TeamDashboardView getDashboard(UUID teamId) {
        Team team = teamCompetitionResolver.requireActiveTeam(teamId);
        Competition competition = teamCompetitionResolver.resolveCurrentCompetition(teamId);

        TeamStateView state = getState(teamId);
        List<TeamRoundResultView> results = getResults(teamId);
        int cumulativePoints = results.isEmpty()
                ? 0
                : results.get(results.size() - 1).cumulativePoints();
        TeamRoundResultView.TeamQualificationView qualification = results.isEmpty()
                ? new TeamRoundResultView.TeamQualificationView(
                        QUALIFICATION_STATUS_NOT_APPLICABLE, null)
                : results.get(results.size() - 1).qualification();
        List<com.mathverse.leaderboard.LeaderboardEntry> leaderboard =
                leaderboardService.getLeaderboardForTeam(teamId, competition.getId());

        boolean paused = Boolean.TRUE.equals(competition.getGlobalPaused());
        TeamDashboardView.CompetitionView competitionView = new TeamDashboardView.CompetitionView(
                competition.getId(),
                competition.getName(),
                competition.getStatus() == null ? null : competition.getStatus().name(),
                paused
        );
        TeamDashboardView.TeamIdentityView teamView = new TeamDashboardView.TeamIdentityView(
                team.getId(),
                team.getTeamName(),
                team.getTeamLoginId()
        );

        return new TeamDashboardView(
                teamView,
                competitionView,
                state,
                results,
                cumulativePoints,
                qualification,
                leaderboard
        );
    }

    // =====================================================================
    // GET /team/state
    // =====================================================================

    @Transactional(readOnly = true)
    public TeamStateView getState(UUID teamId) {
        teamCompetitionResolver.requireActiveTeam(teamId);
        Competition competition = teamCompetitionResolver.resolveCurrentCompetition(teamId);

        List<Round> rounds = roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId());
        Round currentRound = findCurrentRound(rounds);

        Instant serverTime = Instant.now();
        boolean paused = Boolean.TRUE.equals(competition.getGlobalPaused());

        String participationStatus = PARTICIPATION_NOT_PARTICIPATING;
        UUID applicableRoundId = null;
        if (currentRound != null && currentRound.getId() != null) {
            RoundParticipation participation = roundParticipationRepository
                    .findByRoundIdAndTeamId(currentRound.getId(), teamId)
                    .orElse(null);
            if (participation != null && participation.getEligibilityStatus() != null) {
                EligibilityStatus status = participation.getEligibilityStatus();
                participationStatus = status.name();
                if (status == EligibilityStatus.ELIGIBLE
                        && (currentRound.getStatus() == RoundStatus.ACTIVE
                        || currentRound.getStatus() == RoundStatus.PAUSED)
                        && participation.getRound() != null
                        && currentRound.getId().equals(participation.getRound().getId())
                        && participation.getRound().getCompetition() != null
                        && competition.getId().equals(participation.getRound().getCompetition().getId())) {
                    applicableRoundId = currentRound.getId();
                }
            }
        }

        // A team eliminated in a previously published qualifying round has no
        // participation row in the currently shown round. Participation in a
        // played round itself does not prove current eligibility. Elimination
        // must come from persisted Qualification records, never inferred
        // client-side and never rendered as a misleading waiting state.
        boolean currentRoundGrantsParticipation = currentRound != null
                && (currentRound.getStatus() == RoundStatus.ACTIVE
                || currentRound.getStatus() == RoundStatus.PAUSED)
                && EligibilityStatus.ELIGIBLE.name().equals(participationStatus);
        Integer eliminatedAtRoundNumber = null;
        String eliminatedAtRoundName = null;
        Integer eliminationCumulativePoints = null;
        Integer eliminationRequiredPoints = null;
        if (PARTICIPATION_ELIMINATED.equals(participationStatus)) {
            // Defensive support for persisted ELIMINATED participation on the
            // current round; production qualification elimination is recorded in
            // Qualification, not inferred from a missing next-round row.
            eliminatedAtRoundNumber = currentRound == null || currentRound.getRoundNumber() == null
                    ? null : currentRound.getRoundNumber().intValue();
            if (currentRound != null && currentRound.getId() != null) {
                Qualification qualification = qualificationRepository
                        .findByRoundIdAndTeamId(currentRound.getId(), teamId)
                        .orElse(null);
                if (qualification != null) {
                    eliminationCumulativePoints = qualification.getCumulativePoints();
                    eliminationRequiredPoints = qualification.getRequiredPoints();
                }
            }
        } else if (!currentRoundGrantsParticipation) {
            List<Round> publishedQualifyingRounds = new ArrayList<>();
            for (Round round : rounds == null ? List.<Round>of() : rounds) {
                short roundNumber = round.getRoundNumber() == null ? 0 : round.getRoundNumber();
                if (roundNumber >= 1
                        && roundNumber <= QualificationService.MAX_QUALIFYING_ROUND_NUMBER
                        && round.getStatus() == RoundStatus.RESULTS_PUBLISHED
                        && round.getId() != null) {
                    publishedQualifyingRounds.add(round);
                }
            }
            publishedQualifyingRounds.sort(Comparator.comparingInt(
                    (Round r) -> r.getRoundNumber() == null ? 0 : r.getRoundNumber()).reversed());

            for (Round round : publishedQualifyingRounds) {
                Qualification qualification = qualificationRepository
                        .findByRoundIdAndTeamId(round.getId(), teamId)
                        .orElse(null);
                if (qualification == null) {
                    continue;
                }
                if (Boolean.TRUE.equals(qualification.getQualified())) {
                    // Latest recorded qualification outcome for this team is
                    // positive; no elimination has been established.
                    break;
                }
                participationStatus = PARTICIPATION_ELIMINATED;
                eliminatedAtRoundNumber = round.getRoundNumber() == null
                        ? null : round.getRoundNumber().intValue();
                eliminatedAtRoundName = round.getRoundName();
                eliminationCumulativePoints = qualification.getCumulativePoints();
                eliminationRequiredPoints = qualification.getRequiredPoints();
                break;
            }
        }

        if (PARTICIPATION_ELIMINATED.equals(participationStatus) && eliminatedAtRoundName == null
                && eliminatedAtRoundNumber != null) {
            for (Round round : rounds == null ? List.<Round>of() : rounds) {
                if (round.getRoundNumber() != null
                        && round.getRoundNumber().intValue() == eliminatedAtRoundNumber) {
                    eliminatedAtRoundName = round.getRoundName();
                    break;
                }
            }
        }

        TeamStateView.TeamRoundView roundView = currentRound == null ? null : new TeamStateView.TeamRoundView(
                applicableRoundId,
                currentRound.getRoundNumber() == null ? 0 : currentRound.getRoundNumber(),
                currentRound.getRoundName(),
                currentRound.getStatus() == null ? null : currentRound.getStatus().name(),
                currentRound.getDeadlineAt(),
                remainingSeconds(currentRound, serverTime)
        );

        return new TeamStateView(
                serverTime,
                competition.getStatus() == null ? null : competition.getStatus().name(),
                roundView,
                new TeamStateView.TeamParticipationView(
                        participationStatus,
                        eliminatedAtRoundNumber,
                        eliminatedAtRoundName,
                        eliminationCumulativePoints,
                        eliminationRequiredPoints),
                paused
        );
    }

    // =====================================================================
    // GET /team/results
    // =====================================================================

    @Transactional(readOnly = true)
    public List<TeamRoundResultView> getResults(UUID teamId) {
        teamCompetitionResolver.requireActiveTeam(teamId);
        Competition competition = teamCompetitionResolver.resolveCurrentCompetition(teamId);

        UUID competitionId = competition.getId();
        List<Round> rounds = roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId);

        // Per-round scores for this team in this competition only.
        Map<UUID, Integer> totalsByRound = new HashMap<>();
        for (RoundScore score : roundScoreRepository.findByTeamId(teamId)) {
            if (score == null || score.getRound() == null || score.getRound().getId() == null) {
                continue;
            }
            Round scoreRound = score.getRound();
            if (scoreRound.getCompetition() == null
                    || !competitionId.equals(scoreRound.getCompetition().getId())) {
                continue;
            }
            totalsByRound.put(scoreRound.getId(), intValue(score.getTotalPoints()));
        }

        List<Round> published = rounds.stream()
                .filter(r -> r.getStatus() == RoundStatus.RESULTS_PUBLISHED)
                // A participation row is the persisted evidence that this Team
                // entered the round. Do not infer participation from a score:
                // teams can play a round and finish with zero points.
                .filter(r -> roundParticipationRepository
                        .findByRoundIdAndTeamId(r.getId(), teamId)
                        .isPresent())
                .sorted(Comparator.comparingInt(r -> r.getRoundNumber() == null ? 0 : r.getRoundNumber()))
                .toList();

        List<TeamRoundResultView> results = new ArrayList<>(published.size());
        int cumulativePoints = 0;
        for (Round round : published) {
            int roundNumber = round.getRoundNumber() == null ? 0 : round.getRoundNumber();
            int totalPoints = totalsByRound.getOrDefault(round.getId(), 0);
            cumulativePoints += totalPoints;

            Qualification qualification = qualificationRepository.findByRoundIdAndTeamId(round.getId(), teamId)
                    .orElse(null);
            TeamRoundResultView.TeamQualificationView qualificationView = qualificationView(roundNumber, qualification);

            results.add(new TeamRoundResultView(
                    round.getId(),
                    roundNumber,
                    RoundStatus.RESULTS_PUBLISHED.name(),
                    totalPoints,
                    cumulativePoints,
                    qualificationView
            ));
        }

        return results;
    }

    // =====================================================================
    // GET /team/competition — current-competition discovery
    // =====================================================================

    @Transactional(readOnly = true)
    public CurrentCompetitionView getCurrentCompetition(UUID teamId) {
        teamCompetitionResolver.requireActiveTeam(teamId);
        Competition competition = teamCompetitionResolver.resolveCurrentCompetition(teamId);
        return new CurrentCompetitionView(
                competition.getId(),
                competition.getName(),
                competition.getStatus() == null ? null : competition.getStatus().name(),
                Boolean.TRUE.equals(competition.getGlobalPaused())
        );
    }

    // =====================================================================
    // helpers
    // =====================================================================

    private static TeamRoundResultView.TeamQualificationView qualificationView(
            int roundNumber, Qualification qualification) {
        // Round 4 (and any round beyond) creates no further main-round qualification.
        if (roundNumber < 1 || roundNumber > QualificationService.MAX_QUALIFYING_ROUND_NUMBER) {
            return new TeamRoundResultView.TeamQualificationView(QUALIFICATION_STATUS_NOT_APPLICABLE, null);
        }
        if (qualification == null) {
            // Unpublished/incomplete qualification data is never invented.
            return new TeamRoundResultView.TeamQualificationView(QUALIFICATION_STATUS_NOT_APPLICABLE, null);
        }
        int threshold = qualification.getRequiredPoints() == null
                ? QualificationService.qualificationThresholdForRound(roundNumber)
                : qualification.getRequiredPoints();
        return new TeamRoundResultView.TeamQualificationView(
                Boolean.TRUE.equals(qualification.getQualified())
                        ? QUALIFICATION_STATUS_QUALIFIED
                        : QUALIFICATION_STATUS_ELIMINATED,
                threshold
        );
    }

    /** Current round: active/paused first, else earliest unpublished, else last published. */
    private static Round findCurrentRound(List<Round> rounds) {
        if (rounds == null || rounds.isEmpty()) {
            return null;
        }
        List<Round> sorted = new ArrayList<>(rounds);
        sorted.sort(Comparator.comparingInt(r -> r.getRoundNumber() == null ? 0 : r.getRoundNumber()));

        for (Round round : sorted) {
            if (round.getStatus() == RoundStatus.ACTIVE || round.getStatus() == RoundStatus.PAUSED) {
                return round;
            }
        }
        for (Round round : sorted) {
            if (round.getStatus() != RoundStatus.RESULTS_PUBLISHED) {
                return round;
            }
        }
        return sorted.get(sorted.size() - 1);
    }

    private static int remainingSeconds(Round round, Instant serverTime) {
        if (round == null || round.getStatus() == null) {
            return 0;
        }
        if (round.getStatus() == RoundStatus.PAUSED) {
            return Math.max(0, intValue(round.getRemainingSecondsAtPause()));
        }
        if (round.getStatus() != RoundStatus.ACTIVE) {
            return 0;
        }
        Instant deadlineAt = round.getDeadlineAt();
        if (deadlineAt == null || !deadlineAt.isAfter(serverTime)) {
            return 0;
        }
        long remaining = Duration.between(serverTime, deadlineAt).getSeconds();
        return (int) Math.max(0, remaining);
    }

    private static int intValue(Integer value) {
        return value == null ? 0 : value;
    }
}
