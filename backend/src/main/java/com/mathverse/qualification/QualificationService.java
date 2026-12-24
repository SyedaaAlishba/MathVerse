package com.mathverse.qualification;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Finalizes qualification for a completed main round and advances qualified teams.
 * <p>
 * Business rules (PRD §11.1 / DDD §5.12 / API §10.5, verified baseline):
 * <ul>
 *   <li>Cumulative points = {@code SUM(round_scores.total_points)} for the team across
 *       all rounds <b>of the same competition</b> up to and including the round being
 *       finalized; scores from other competitions never count. Super Over never counts.</li>
 *   <li>Qualification thresholds: R1→R2 {@code 810}, R2→R3 {@code 1620}, R3→R4 {@code 2430}
 *       (60% of cumulative maximum at that point). Round 4 has no further main qualification.</li>
 *   <li>All teams at/above threshold advance; no fixed qualifier cap; no manual overrides.</li>
 *   <li>Only {@code ACTIVE} teams advance; inactive teams are never qualified.</li>
 *   <li>A {@link Qualification} row is recorded for every participating active team with
 *       non-null {@code verified_at}; {@code verified_by} is non-null for {@code ADMIN}
 *       finalization (an authorized Admin acted as verifier) and null for {@code SYSTEM}
 *       finalization (automatic round-close flow, no fake Admin verifier); {@code qualified}
 *       matches {@code cumulativePoints >= requiredPoints} (enforced by DB check).</li>
 *   <li>Next-round {@link RoundParticipation} rows ({@link EligibilityStatus#ELIGIBLE}) are
 *       created <b>only</b> for qualified teams, only in the next round of the same
 *       competition, and only if one does not already exist
 *       ({@code uq_round_participation_round_team}); repeated execution never duplicates.</li>
 *   <li>Missing score rows count as zero; they never fail qualification evaluation.</li>
 * </ul>
 * Qualification verification and participation creation occur in a single {@code @Transactional}
 * operation; any failure rolls back the complete qualification state. A transactional
 * advisory lock serializes concurrent execution for the same round; existing rows are
 * re-checked before insert and the database uniqueness constraints remain authoritative.
 */
@Service
public class QualificationService {

    /** R1→R2 cumulative threshold. */
    public static final int QUALIFICATION_THRESHOLD_ROUND_1 = 810;
    /** R2→R3 cumulative threshold. */
    public static final int QUALIFICATION_THRESHOLD_ROUND_2 = 1620;
    /** R3→R4 cumulative threshold. */
    public static final int QUALIFICATION_THRESHOLD_ROUND_3 = 2430;
    /** Only rounds 1..3 produce main-round qualification; round 4 does not. */
    public static final int MAX_QUALIFYING_ROUND_NUMBER = 3;

    private final RoundRepository roundRepository;
    private final RoundScoreRepository roundScoreRepository;
    private final QualificationRepository qualificationRepository;
    private final RoundParticipationRepository roundParticipationRepository;
    private final AdminUserRepository adminUserRepository;
    private final AuditLogService auditLogService;

    public QualificationService(
            RoundRepository roundRepository,
            RoundScoreRepository roundScoreRepository,
            QualificationRepository qualificationRepository,
            RoundParticipationRepository roundParticipationRepository,
            AdminUserRepository adminUserRepository,
            AuditLogService auditLogService
    ) {
        this.roundRepository = roundRepository;
        this.roundScoreRepository = roundScoreRepository;
        this.qualificationRepository = qualificationRepository;
        this.roundParticipationRepository = roundParticipationRepository;
        this.adminUserRepository = adminUserRepository;
        this.auditLogService = auditLogService;
    }

    /**
     * Cumulative qualification threshold for advancing past the given main round number.
     *
     * @param roundNumber main round number (1..3); round 4 has no qualification
     * @return required cumulative points (810 / 1620 / 2430)
     */
    public static int qualificationThresholdForRound(int roundNumber) {
        return switch (roundNumber) {
            case 1 -> QUALIFICATION_THRESHOLD_ROUND_1;
            case 2 -> QUALIFICATION_THRESHOLD_ROUND_2;
            case 3 -> QUALIFICATION_THRESHOLD_ROUND_3;
            default -> throw new InvalidStateTransitionException(
                    "Qualification applies only to rounds 1-" + MAX_QUALIFYING_ROUND_NUMBER
                            + "; round " + roundNumber + " has no further main qualification");
        };
    }

    /**
     * Automatic qualification finalization used when a round closes.
     * No Admin is involved: {@code verifiedBy} is null and
     * {@code finalizationSource} is {@code SYSTEM}, so no fake Admin
     * verifier is implied.
     */
    @Transactional
    public List<Qualification> qualifyRoundAutomatically(UUID roundId) {
        requireNotNullRoundId(roundId);
        return qualifyRoundInternal(roundId, null, FinalizationSource.SYSTEM);
    }

    /**
     * Finalize qualification for a closed main round (rounds 1-3) and advance qualified teams.
     * Idempotent: repeated execution for the same round never duplicates {@link Qualification}
     * rows or next-round {@link RoundParticipation}.
     *
     * @param roundId closed round to finalize
     * @param verifiedBy authorized ACTIVE admin recorded as the verifying admin
     * @return all {@link Qualification} records for the round (newly created or pre-existing)
     */
    @Transactional
    public List<Qualification> qualifyRound(UUID roundId, AdminUser verifiedBy) {
        requireActiveAdmin(verifiedBy);
        requireNotNullRoundId(roundId);
        return qualifyRoundInternal(roundId, verifiedBy, FinalizationSource.ADMIN);
    }

    private List<Qualification> qualifyRoundInternal(UUID roundId, AdminUser verifiedBy, FinalizationSource finalizationSource) {

        Round round = roundRepository.findById(roundId)
                .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId));

        Competition competition = round.getCompetition();
        if (competition == null || competition.getId() == null) {
            throw new ResourceNotFoundException("Round belongs to no competition");
        }
        if (competition.getStatus() == CompetitionStatus.COMPLETED
                || competition.getStatus() == CompetitionStatus.ARCHIVED
                || competition.getStatus() == CompetitionStatus.CANCELLED) {
            throw new InvalidStateTransitionException(
                    "Qualification is not allowed for a " + competition.getStatus() + " competition");
        }
        UUID competitionId = competition.getId();

        Short roundNumberShort = round.getRoundNumber();
        if (roundNumberShort == null) {
            throw new InvalidStateTransitionException("Round number is required for qualification");
        }
        int roundNumber = roundNumberShort;
        int requiredPoints = qualificationThresholdForRound(roundNumber); // rejects round 4+

        // Lifecycle: qualification requires a closed round; never run while results are pending scoring.
        RoundStatus status = round.getStatus();
        if (status == null || status == RoundStatus.READY || status == RoundStatus.ACTIVE || status == RoundStatus.PAUSED) {
            throw new InvalidStateTransitionException(
                    "Qualification requires a closed round; current status: " + status);
        }

        // Serialize concurrent qualification for this round (DB uniqueness remains authoritative).
        roundRepository.acquireRoundWriteLock();

        // Cumulative points per team across rounds 1..N of THIS competition only. Missing rows = 0.
        List<Round> roundsUpToCurrent = roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId).stream()
                .filter(r -> r.getRoundNumber() != null && r.getRoundNumber() <= roundNumber)
                .toList();

        Map<UUID, Integer> cumulativeByTeam = new HashMap<>();
        for (Round scoredRound : roundsUpToCurrent) {
            for (RoundScore score : roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(scoredRound.getId())) {
                if (score.getTeam() == null || score.getTeam().getId() == null) {
                    continue;
                }
                cumulativeByTeam.merge(score.getTeam().getId(), intValue(score.getTotalPoints()), Integer::sum);
            }
        }

        // Participating active teams for THIS round. Source: round_participation + round_scores.
        Map<UUID, Team> candidates = new LinkedHashMap<>();
        for (RoundParticipation participation : roundParticipationRepository.findByRoundId(roundId)) {
            addCandidate(candidates, participation.getTeam());
        }
        for (RoundScore score : roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(roundId)) {
            addCandidate(candidates, score.getTeam());
        }

        Optional<Round> nextRound = roundRepository.findByCompetitionIdAndRoundNumber(
                competitionId, (short) (roundNumber + 1));

        Instant now = Instant.now();
        List<Qualification> results = new ArrayList<>();
        int createdQualifications = 0;
        int createdParticipations = 0;

        for (Team team : candidates.values()) {
            UUID teamId = team.getId();

            // Only ACTIVE teams advance; inactive teams are not qualified.
            if (team.getStatus() != TeamStatus.ACTIVE) {
                continue;
            }

            int cumulativePoints = cumulativeByTeam.getOrDefault(teamId, 0);
            boolean qualified = cumulativePoints >= requiredPoints;

            Qualification qualification = qualificationRepository.findByRoundIdAndTeamId(roundId, teamId)
                    .orElse(null);
            if (qualification == null) {
                Qualification fresh = new Qualification();
                fresh.setRound(round);
                fresh.setTeam(team);
                fresh.setCumulativePoints(cumulativePoints);
                fresh.setRequiredPoints(requiredPoints);
                fresh.setQualified(qualified);
                fresh.setVerifiedBy(verifiedBy);
                fresh.setVerifiedAt(now);
                fresh.setCreatedAt(now);
                fresh.setFinalizationSource(finalizationSource);
                fresh.assertSourceConsistency();
                qualification = qualificationRepository.save(fresh);
                createdQualifications++;
            }
            results.add(qualification);

            // Next-round participation only for qualified active teams; never duplicate.
            if (qualified && nextRound.isPresent()) {
                UUID nextRoundId = nextRound.get().getId();
                if (roundParticipationRepository.findByRoundIdAndTeamId(nextRoundId, teamId).isEmpty()) {
                    RoundParticipation participation = new RoundParticipation(
                            nextRound.get(), team, EligibilityStatus.ELIGIBLE, now, now);
                    roundParticipationRepository.save(participation);
                    createdParticipations++;
                }
            }
        }

        if (createdQualifications > 0 || createdParticipations > 0) {
            Map<String, Object> details = new HashMap<>();
            details.put("competition_id", competitionId.toString());
            details.put("round_number", roundNumber);
            details.put("required_points", requiredPoints);
            details.put("qualified_teams", results.stream().filter(q -> Boolean.TRUE.equals(q.getQualified())).count());
            details.put("created_qualifications", createdQualifications);
            details.put("created_participations", createdParticipations);
            details.put("finalization_source", finalizationSource.name());
            if (finalizationSource == FinalizationSource.SYSTEM) {
                // System-initiated finalization: do NOT record as manual admin verification.
                auditLogService.recordSystemEvent(
                        "QUALIFICATION_FINALIZED",
                        "ROUND",
                        roundId,
                        details
                );
            } else {
                auditLogService.recordAdminEvent(
                        verifiedBy,
                        "QUALIFICATION_FINALIZED",
                        "ROUND",
                        roundId,
                        details
                );
            }
        }

        return results;
    }

    /**
     * Documented contract alias for {@link #qualifyRound(UUID, AdminUser)}.
     * Verify round results and finalize qualification for rounds 1-3.
     */
    @Transactional
    public List<Qualification> verifyRoundResults(UUID roundId, AdminUser verifiedBy) {
        return qualifyRound(roundId, verifiedBy);
    }

    /**
     * Convenience overload resolving the verifying admin by id.
     */
    @Transactional
    public List<Qualification> qualifyRound(UUID roundId, UUID verifiedByAdminId) {
        return qualifyRound(roundId, requireAdmin(verifiedByAdminId));
    }

    /**
     * Documented contract alias resolving the verifying admin by id.
     */
    @Transactional
    public List<Qualification> verifyRoundResults(UUID roundId, UUID verifiedByAdminId) {
        return qualifyRound(roundId, requireAdmin(verifiedByAdminId));
    }

    // ---------------------------------------------------------------- helpers

    private static void requireNotNullRoundId(UUID roundId) {
        if (roundId == null) {
            throw new InvalidRequestException("roundId must not be null");
        }
    }

    private AdminUser requireAdmin(UUID adminId) {
        if (adminId == null) {
            throw new InvalidRequestException("verifiedByAdminId must not be null");
        }
        AdminUser admin = adminUserRepository.findById(adminId)
                .orElseThrow(() -> new ResourceNotFoundException("Admin not found: " + adminId));
        requireActiveAdmin(admin);
        return admin;
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null || actingAdmin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }

    private static void addCandidate(Map<UUID, Team> candidates, Team team) {
        if (team == null || team.getId() == null) {
            return;
        }
        candidates.putIfAbsent(team.getId(), team);
    }

    private static int intValue(Integer value) {
        return value == null ? 0 : value;
    }
}
