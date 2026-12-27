package com.mathverse.admin;

import com.mathverse.audit.AuditLogPageResponse;
import com.mathverse.audit.AuditLogService;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.round.Round;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.team.TeamRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Admin operations service (API Specification §15). Provides the admin-only
 * paginated audit-log search and the operational monitoring snapshot.
 */
@Service
public class AdminService {

    private final AuditLogService auditLogService;
    private final CompetitionRepository competitionRepository;
    private final RoundRepository roundRepository;
    private final TeamRepository teamRepository;
    private final SubmissionRepository submissionRepository;

    public AdminService(
            AuditLogService auditLogService,
            CompetitionRepository competitionRepository,
            RoundRepository roundRepository,
            TeamRepository teamRepository,
            SubmissionRepository submissionRepository
    ) {
        this.auditLogService = auditLogService;
        this.competitionRepository = competitionRepository;
        this.roundRepository = roundRepository;
        this.teamRepository = teamRepository;
        this.submissionRepository = submissionRepository;
    }

    /**
     * Paginated audit-log retrieval for authorized admins (API Specification §15.1).
     * Delegates to {@link AuditLogService#searchAuditLogs}.
     */
    @Transactional(readOnly = true)
    public AuditLogPageResponse searchAuditLogs(
            UUID actorId,
            String action,
            String entityType,
            UUID entityId,
            Instant from,
            Instant to,
            int page,
            int size) {
        return auditLogService.searchAuditLogs(actorId, action, entityType, entityId, from, to, page, size);
    }

    /**
     * Operational monitoring snapshot for authorized admins (API Specification §15.2):
     * competition status, current round, active/paused state, participating team count,
     * submission count, pending verification, and health indicators. Never exposes
     * credentials, secrets, answer keys, or other teams' private data.
     */
    @Transactional(readOnly = true)
    public AdminMonitoringResponse getMonitoringSnapshot() {
        Competition competition = competitionRepository.findFirstByOrderByCreatedAtDesc().orElse(null);
        if (competition == null) {
            // No competition configured yet: return an empty monitoring snapshot
            // instead of 404, so admin pages render "No Competition Available"
            // without spurious 404 error responses.
            return new AdminMonitoringResponse(
                    null, null, null, false,
                    null, 0, 0, 0, List.of());
        }

        String competitionStatus = competition.getStatus() != null ? competition.getStatus().name() : null;
        boolean globalPaused = competition.getGlobalPaused() != null && competition.getGlobalPaused();

        List<Round> currentCompetitionRounds =
                roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competition.getId());
        Round currentRound = currentCompetitionRounds.stream()
                .filter(round -> round.getStatus() == RoundStatus.ACTIVE || round.getStatus() == RoundStatus.PAUSED)
                .findFirst()
                .orElse(null);
        AdminMonitoringResponse.AdminRoundView currentRoundView = currentRound == null
                ? null
                : new AdminMonitoringResponse.AdminRoundView(
                        currentRound.getId(),
                        currentRound.getRoundName(),
                        currentRound.getRoundNumber(),
                        currentRound.getStatus().name(),
                        currentRound.getDeadlineAt(),
                        remainingSeconds(currentRound));

        long participatingTeamCount = teamRepository.findActiveTeamsForCompetition(competition.getId()).size();
        long submissionCount = currentRound != null && currentRound.getId() != null
                ? submissionRepository.findByRoundId(currentRound.getId()).size()
                : 0;
        // Monitoring must describe the current competition only; historical
        // completed/archived competitions must never inflate current status.
        long pendingVerificationCount = currentCompetitionRounds.stream()
                .filter(round -> round.getStatus() == RoundStatus.RESULTS_PENDING)
                .count();
        long expiredActiveRoundCount = currentCompetitionRounds.stream()
                .filter(round -> round.getStatus() == RoundStatus.ACTIVE)
                .filter(round -> round.getDeadlineAt() != null)
                .filter(round -> !round.getDeadlineAt().isAfter(Instant.now()))
                .filter(round -> !globalPaused)
                .count();

        List<AdminMonitoringResponse.AdminHealthIndicator> healthIndicators = List.of(
                new AdminMonitoringResponse.AdminHealthIndicator(
                        "ROUND_CLOSURE",
                        expiredActiveRoundCount == 0 ? "HEALTHY" : "DEGRADED"));

        return new AdminMonitoringResponse(
                competition.getId().toString(),
                competition.getName(),
                competitionStatus,
                globalPaused,
                currentRoundView,
                participatingTeamCount,
                submissionCount,
                pendingVerificationCount,
                healthIndicators);
    }

    private static Integer remainingSeconds(Round round) {
        if (round.getStatus() == RoundStatus.PAUSED) {
            return round.getRemainingSecondsAtPause() == null ? 0 : round.getRemainingSecondsAtPause();
        }
        if (round.getDeadlineAt() == null) {
            return 0;
        }
        return (int) Math.max(0, java.time.Duration.between(Instant.now(), round.getDeadlineAt()).getSeconds());
    }
}
