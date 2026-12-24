package com.mathverse.competition;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.round.Round;
import com.mathverse.round.RoundStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Permanent, transactional deletion of ONE competition. Only competition-owned
 * records are removed; shared Team and Question master records, other
 * competitions, and append-only audit history are preserved. A final
 * {@code COMPETITION_DELETED} audit event is appended.
 *
 * <p>Safety constraints:</p>
 * <ul>
 *   <li>Authenticated ACTIVE Admin required.</li>
 *   <li>Explicit confirmation matching the exact competition name.</li>
 *   <li>Blocked while the competition is ACTIVE or any round is ACTIVE/PAUSED.</li>
 *   <li>Deletion order respects every foreign key; any failure rolls back the
 *       entire transaction.</li>
 *   <li>Teams and questions are never deleted; scoring, submission and Super
 *       Over history for OTHER competitions is untouched.</li>
 * </ul>
 */
@Service
public class CompetitionDeletionService {

    private final CompetitionRepository competitionRepository;
    private final ObjectProvider<CompetitionDeletionExecutor> deletionExecutor;

    @PersistenceContext
    private EntityManager entityManager;

    public CompetitionDeletionService(
            CompetitionRepository competitionRepository,
            ObjectProvider<CompetitionDeletionExecutor> deletionExecutor
    ) {
        this.competitionRepository = competitionRepository;
        this.deletionExecutor = deletionExecutor;
    }

    /** Read-only preview of what permanent deletion would affect. */
    @Transactional(readOnly = true)
    public CompetitionDeletionImpactView preview(UUID competitionId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        Competition competition = requireCompetition(competitionId);
        return buildImpact(competition, currentBlockers(competition));
    }

    /**
     * Permanently delete one competition + records exclusively owned by it.
     *
     * <p>Uses a transaction-level advisory lock to serialize deletions and
     * revalidates all eligibility + dependency checks under the lock, so that
     * no concurrent operation can change the competition state or its
     * dependencies between validation and deletion.</p>
     *
     * @param confirmationName must match the exact competition name
     */
    @PreAuthorize("hasRole('ADMIN')")
    public void deleteCompetition(UUID competitionId, String confirmationName, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        CompetitionDeletionAuthorization.requireAuthenticatedAdmin(actingAdmin.getId());
        deletionExecutor.getObject().deleteCompetition(competitionId, confirmationName, actingAdmin.getId());
    }

    private List<String> currentBlockers(Competition competition) {
        List<String> blockers = new ArrayList<>();
        UUID cid = competition.getId();
        if (competition.getStatus() == CompetitionStatus.ACTIVE) {
            blockers.add("competition is ACTIVE; end it first");
        }
        List<Round> rounds = entityManager.createQuery(
                        "SELECT r FROM Round r WHERE r.competition.id = :competitionId ORDER BY r.roundNumber ASC",
                        Round.class)
                .setParameter("competitionId", cid)
                .getResultList();
        for (Round round : rounds) {
            if (round.getStatus() == RoundStatus.ACTIVE) {
                blockers.add("round " + round.getRoundNumber() + " is " + round.getStatus());
            } else if (round.getStatus() == RoundStatus.PAUSED
                    && competition.getStatus() == CompetitionStatus.ACTIVE) {
                blockers.add("round " + round.getRoundNumber() + " is " + round.getStatus());
            }
        }
        return blockers;
    }

    private CompetitionDeletionImpactView buildImpact(Competition competition, List<String> blockers) {
        UUID cid = competition.getId();
        List<Round> rounds = entityManager.createQuery(
                        "SELECT r FROM Round r WHERE r.competition.id = :competitionId ORDER BY r.roundNumber ASC",
                        Round.class)
                .setParameter("competitionId", cid)
                .getResultList();
        int roundCount = rounds.size();

        int roundParticipation = count("""
                SELECT COUNT(*) FROM round_participation rp
                JOIN rounds r ON r.id = rp.round_id WHERE r.competition_id = :cid
                """, cid);
        int roundScores = count("""
                SELECT COUNT(*) FROM round_scores rs
                JOIN rounds r ON r.id = rs.round_id WHERE r.competition_id = :cid
                """, cid);
        int qualifications = count("""
                SELECT COUNT(*) FROM qualifications q
                JOIN rounds r ON r.id = q.round_id WHERE r.competition_id = :cid
                """, cid);
        int assignedQuestions = count("""
                SELECT COUNT(*) FROM round_questions rq
                JOIN rounds r ON r.id = rq.round_id WHERE r.competition_id = :cid
                """, cid);
        int submissions = count("SELECT COUNT(*) FROM submissions WHERE competition_id = :cid", cid);
        int scoreEvents = count("""
                SELECT COUNT(*) FROM score_events se
                JOIN submissions s ON s.id = se.submission_id WHERE s.competition_id = :cid
                """, cid);
        int teams = count("SELECT COUNT(*) FROM competition_teams WHERE competition_id = :cid", cid);
        int tieBreaks = count("SELECT COUNT(*) FROM tie_breaks WHERE competition_id = :cid", cid);
        int tieBreakQuestions = count("""
                SELECT COUNT(*) FROM tie_break_questions tbq
                JOIN tie_breaks tb ON tb.id = tbq.tie_break_id WHERE tb.competition_id = :cid
                """, cid);
        int tieBreakParticipants = count("""
                SELECT COUNT(*) FROM tie_break_participants tbp
                JOIN tie_breaks tb ON tb.id = tbp.tie_break_id WHERE tb.competition_id = :cid
                """, cid);
        int auditCount = count("""
                SELECT COUNT(*) FROM audit_logs
                WHERE entity_type = 'COMPETITION' AND entity_id = :cid
                """, cid);

        return new CompetitionDeletionImpactView(
                cid,
                competition.getName(),
                competition.getStatus() == null ? null : competition.getStatus().name(),
                roundCount,
                teams,
                assignedQuestions,
                submissions,
                scoreEvents,
                roundScores,
                qualifications,
                roundParticipation,
                tieBreaks,
                tieBreakQuestions,
                tieBreakParticipants,
                auditCount,
                true,
                true,
                true,
                true,
                blockers
        );
    }

    private int count(String sql, UUID cid) {
        Object result = entityManager.createNativeQuery(sql)
                .setParameter("cid", cid)
                .getSingleResult();
        if (result == null) {
            return 0;
        }
        if (result instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(result.toString());
    }

    private Competition requireCompetition(UUID competitionId) {
        if (competitionId == null) {
            throw new InvalidRequestException("competitionId must not be null");
        }
        return competitionRepository.findById(competitionId)
                .orElseThrow(() -> new ResourceNotFoundException("Competition not found: " + competitionId));
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null || actingAdmin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }
}
