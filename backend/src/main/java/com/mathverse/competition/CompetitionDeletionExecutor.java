package com.mathverse.competition;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLog;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.round.Round;
import com.mathverse.round.RoundStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@Lazy
public class CompetitionDeletionExecutor {

    private static final String DELETION_SETTING = "mathverse.competition_deletion";

    private final AuditLogService auditLogService;

    @PersistenceContext(unitName = "mathverseCompetitionDeletion")
    private EntityManager entityManager;

    public CompetitionDeletionExecutor(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(transactionManager = "competitionDeletionTransactionManager")
    public void deleteCompetition(UUID competitionId, String confirmationName, UUID actingAdminId) {
        CompetitionDeletionAuthorization.requireAuthenticatedAdmin(actingAdminId);

        AdminUser actingAdmin = entityManager.find(AdminUser.class, actingAdminId);
        requireActiveAdmin(actingAdmin);

        entityManager.createNativeQuery("SELECT pg_advisory_xact_lock(900007)").getSingleResult();

        Competition competition = requireCompetition(competitionId);
        UUID competitionIdValue = competition.getId();
        String name = competition.getName() == null ? "" : competition.getName();

        if (confirmationName == null || !name.equals(confirmationName)) {
            throw new InvalidRequestException(
                    "Confirmation name does not match. Type the exact competition name: " + name);
        }

        List<String> blockers = currentBlockers(competition);
        if (!blockers.isEmpty()) {
            throw new InvalidStateTransitionException(
                    "Competition cannot be permanently deleted: " + String.join("; ", blockers));
        }

        CompetitionDeletionImpactView impact = buildImpact(competition, List.of());

        entityManager.createNativeQuery("SELECT set_config(:key, 'true', true)")
                .setParameter("key", DELETION_SETTING)
                .getSingleResult();

        exec("""
                DELETE FROM score_events
                WHERE submission_id IN (SELECT id FROM submissions WHERE competition_id = :cid)
                """, competitionIdValue);
        exec("DELETE FROM score_events WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = :cid)",
                competitionIdValue);
        exec("DELETE FROM submissions WHERE competition_id = :cid", competitionIdValue);
        exec("""
                DELETE FROM submissions
                WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = :cid)
                """, competitionIdValue);
        exec("""
                DELETE FROM submissions
                WHERE tie_break_question_id IN (
                    SELECT tbq.id FROM tie_break_questions tbq
                    JOIN tie_breaks tb ON tb.id = tbq.tie_break_id
                    WHERE tb.competition_id = :cid
                )
                """, competitionIdValue);

        exec("DELETE FROM qualifications WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = :cid)",
                competitionIdValue);
        exec("DELETE FROM round_scores WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = :cid)",
                competitionIdValue);
        exec("DELETE FROM round_participation WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = :cid)",
                competitionIdValue);
        exec("DELETE FROM round_questions WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = :cid)",
                competitionIdValue);

        exec("""
                DELETE FROM tie_break_questions
                WHERE tie_break_id IN (SELECT id FROM tie_breaks WHERE competition_id = :cid)
                """, competitionIdValue);
        exec("""
                DELETE FROM tie_break_participants
                WHERE tie_break_id IN (SELECT id FROM tie_breaks WHERE competition_id = :cid)
                """, competitionIdValue);
        exec("DELETE FROM tie_breaks WHERE competition_id = :cid", competitionIdValue);

        exec("""
                UPDATE questions SET round_id = NULL
                WHERE round_id IN (SELECT id FROM rounds WHERE competition_id = :cid)
                """, competitionIdValue);
        exec("DELETE FROM rounds WHERE competition_id = :cid", competitionIdValue);
        exec("DELETE FROM competition_teams WHERE competition_id = :cid", competitionIdValue);
        exec("DELETE FROM competitions WHERE id = :cid", competitionIdValue);

        entityManager.clear();

        AuditLog deletionEvent = auditLogService.buildAdminEvent(
                actingAdmin,
                "COMPETITION_DELETED",
                "COMPETITION",
                competitionIdValue,
                Map.of(
                        "name", name,
                        "rounds_removed", impact.rounds(),
                        "teams_detached", impact.teams(),
                        "questions_unassigned", impact.assignedQuestions(),
                        "submissions_removed", impact.submissions(),
                        "score_events_removed", impact.scoreEvents(),
                        "super_over_records_removed",
                        impact.superOverTieBreaks() + impact.superOverQuestions() + impact.superOverParticipants(),
                        "shared_teams_preserved", true,
                        "shared_questions_preserved", true,
                        "audit_history_preserved", true
                )
        );
        entityManager.persist(deletionEvent);
        entityManager.flush();
    }

    private void exec(String sql, UUID competitionId) {
        try {
            entityManager.createNativeQuery(sql)
                    .setParameter("cid", competitionId)
                    .executeUpdate();
        } catch (RuntimeException exception) {
            if (exception instanceof InvalidStateTransitionException invalidState) {
                throw invalidState;
            }
            throw new InvalidStateTransitionException(
                    "Competition cannot be permanently deleted; a dependency blocked removal: "
                            + rootMessage(exception));
        }
    }

    private List<String> currentBlockers(Competition competition) {
        List<String> blockers = new ArrayList<>();
        if (competition.getStatus() == CompetitionStatus.ACTIVE) {
            blockers.add("competition is ACTIVE; end it first");
        }
        List<Round> rounds = entityManager.createQuery(
                        "SELECT r FROM Round r WHERE r.competition.id = :competitionId ORDER BY r.roundNumber ASC",
                        Round.class)
                .setParameter("competitionId", competition.getId())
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
        UUID competitionId = competition.getId();
        List<Round> rounds = entityManager.createQuery(
                        "SELECT r FROM Round r WHERE r.competition.id = :competitionId ORDER BY r.roundNumber ASC",
                        Round.class)
                .setParameter("competitionId", competitionId)
                .getResultList();

        return new CompetitionDeletionImpactView(
                competitionId,
                competition.getName(),
                competition.getStatus() == null ? null : competition.getStatus().name(),
                rounds.size(),
                count("SELECT COUNT(*) FROM competition_teams WHERE competition_id = :cid", competitionId),
                count("""
                        SELECT COUNT(*) FROM round_questions rq
                        JOIN rounds r ON r.id = rq.round_id WHERE r.competition_id = :cid
                        """, competitionId),
                count("SELECT COUNT(*) FROM submissions WHERE competition_id = :cid", competitionId),
                count("""
                        SELECT COUNT(*) FROM score_events se
                        JOIN submissions s ON s.id = se.submission_id WHERE s.competition_id = :cid
                        """, competitionId),
                count("""
                        SELECT COUNT(*) FROM round_scores rs
                        JOIN rounds r ON r.id = rs.round_id WHERE r.competition_id = :cid
                        """, competitionId),
                count("""
                        SELECT COUNT(*) FROM qualifications q
                        JOIN rounds r ON r.id = q.round_id WHERE r.competition_id = :cid
                        """, competitionId),
                count("""
                        SELECT COUNT(*) FROM round_participation rp
                        JOIN rounds r ON r.id = rp.round_id WHERE r.competition_id = :cid
                        """, competitionId),
                count("SELECT COUNT(*) FROM tie_breaks WHERE competition_id = :cid", competitionId),
                count("""
                        SELECT COUNT(*) FROM tie_break_questions tbq
                        JOIN tie_breaks tb ON tb.id = tbq.tie_break_id WHERE tb.competition_id = :cid
                        """, competitionId),
                count("""
                        SELECT COUNT(*) FROM tie_break_participants tbp
                        JOIN tie_breaks tb ON tb.id = tbp.tie_break_id WHERE tb.competition_id = :cid
                        """, competitionId),
                count("""
                        SELECT COUNT(*) FROM audit_logs
                        WHERE entity_type = 'COMPETITION' AND entity_id = :cid
                        """, competitionId),
                true,
                true,
                true,
                true,
                blockers
        );
    }

    private int count(String sql, UUID competitionId) {
        Object result = entityManager.createNativeQuery(sql)
                .setParameter("cid", competitionId)
                .getSingleResult();
        if (result instanceof Number number) {
            return number.intValue();
        }
        return result == null ? 0 : Integer.parseInt(result.toString());
    }

    private Competition requireCompetition(UUID competitionId) {
        if (competitionId == null) {
            throw new InvalidRequestException("competitionId must not be null");
        }
        Competition competition = entityManager.find(Competition.class, competitionId);
        if (competition == null) {
            throw new ResourceNotFoundException("Competition not found: " + competitionId);
        }
        return competition;
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null || actingAdmin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }

    private static String rootMessage(Throwable exception) {
        Throwable root = exception;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return message == null ? exception.getClass().getSimpleName() : message;
    }
}
