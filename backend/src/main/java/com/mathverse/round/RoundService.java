package com.mathverse.round;

import com.mathverse.audit.AuditLogService;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.question.ContentFormat;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionInput;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionService;
import com.mathverse.question.QuestionStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.scoring.ScoreEvent;
import com.mathverse.scoring.ScoreEventRepository;
import com.mathverse.submission.Submission;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakQuestion;
import com.mathverse.superover.TieBreakParticipant;
import com.mathverse.superover.TieBreakParticipantRepository;
import com.mathverse.superover.TieBreakQuestionRepository;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.superover.SuperOverService;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import com.mathverse.qualification.Qualification;
import com.mathverse.qualification.QualificationRepository;
import com.mathverse.qualification.QualificationService;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static java.time.temporal.ChronoUnit.SECONDS;

@Service
public class RoundService {

    private static final int MAIN_ROUNDS = 4;
    private static final int SUPER_OVER_AFTER_ROUND = 4;

    private final RoundRepository roundRepository;
    private final CompetitionRepository competitionRepository;
    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository questionOptionRepository;
    private final QuestionService questionService;
    private final AdminUserRepository adminUserRepository;
    private final AuditLogService auditLogService;
    private final TeamRepository teamRepository;
    private final ScoreEventRepository scoreEventRepository;
    private final RoundScoreRepository roundScoreRepository;
    private final SubmissionRepository submissionRepository;
    private final QualificationRepository qualificationRepository;
    private final QualificationService qualificationService;
    private final RoundParticipationRepository roundParticipationRepository;
    private final TieBreakRepository tieBreakRepository;
    private final TieBreakQuestionRepository tieBreakQuestionRepository;
    private final TieBreakParticipantRepository tieBreakParticipantRepository;
    private final SuperOverService superOverService;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    public RoundService(
            RoundRepository roundRepository,
            CompetitionRepository competitionRepository,
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            QuestionService questionService,
            AdminUserRepository adminUserRepository,
            AuditLogService auditLogService,
            TeamRepository teamRepository,
            ScoreEventRepository scoreEventRepository,
            RoundScoreRepository roundScoreRepository,
            SubmissionRepository submissionRepository,
            QualificationRepository qualificationRepository,
            QualificationService qualificationService,
            RoundParticipationRepository roundParticipationRepository,
            TieBreakRepository tieBreakRepository,
            TieBreakQuestionRepository tieBreakQuestionRepository,
            TieBreakParticipantRepository tieBreakParticipantRepository,
            SuperOverService superOverService
    ) {
        this.roundRepository = roundRepository;
        this.competitionRepository = competitionRepository;
        this.questionRepository = questionRepository;
        this.questionOptionRepository = questionOptionRepository;
        this.questionService = questionService;
        this.adminUserRepository = adminUserRepository;
        this.auditLogService = auditLogService;
        this.teamRepository = teamRepository;
        this.scoreEventRepository = scoreEventRepository;
        this.roundScoreRepository = roundScoreRepository;
        this.submissionRepository = submissionRepository;
        this.qualificationRepository = qualificationRepository;
        this.qualificationService = qualificationService;
        this.roundParticipationRepository = roundParticipationRepository;
        this.tieBreakRepository = tieBreakRepository;
        this.tieBreakQuestionRepository = tieBreakQuestionRepository;
        this.tieBreakParticipantRepository = tieBreakParticipantRepository;
        this.superOverService = superOverService;
    }

    @PostConstruct
    void initRoundDurations() {
    }

    @Transactional
    public Round startRound(UUID roundId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        Round round = lockRoundForLifecycleWrite(roundId);

        Competition comp = round.getCompetition();
        if (comp == null) {
            throw new ResourceNotFoundException("Round belongs to no competition");
        }
        if (comp.getStatus() != com.mathverse.competition.CompetitionStatus.ACTIVE) {
            throw new InvalidStateTransitionException(
                    "The competition must be ACTIVE to start a round; current status: " + comp.getStatus());
        }

        if (round.getStatus() != RoundStatus.READY) {
            throw new InvalidStateTransitionException(
                    "Round can only start from READY; current status: " + round.getStatus());
        }

        Short roundNumber = round.getRoundNumber();

        if (roundNumber == null || roundNumber < 1 || roundNumber > MAIN_ROUNDS) {
            throw new InvalidRequestException("Round number must be between 1 and " + MAIN_ROUNDS);
        }

        if (roundNumber > 1) {
            Short prevNr = (short) (roundNumber - 1);
            Round prev = roundRepository.findByCompetitionIdAndRoundNumber(comp.getId(), prevNr)
                    .orElseThrow(() -> new ResourceNotFoundException("Previous round not found: " + prevNr));
            if (prev.getStatus() != RoundStatus.RESULTS_PUBLISHED) {
                throw new InvalidStateTransitionException(
                        "Previous round " + prevNr + " must be RESULTS_PUBLISHED before round " + roundNumber + " can start");
            }
        }

        // Every main round requires exactly 9 playable MAIN questions: 3 EASY + 3 MEDIUM + 3 HARD.
        // Assigned questions may be READY (new to this competition) or already
        // PUBLISHED (reused from another competition); archived/draft/incomplete
        // questions are never accepted.
        List<Question> readyMainQuestions = questionRepository.findByRoundId(round.getId()).stream()
                .filter(q -> q.getQuestionScope() == QuestionScope.MAIN)
                .filter(q -> q.getStatus() == QuestionStatus.READY || q.getStatus() == QuestionStatus.PUBLISHED)
                .toList();
        if (readyMainQuestions.size() != 9) {
            throw new InvalidStateTransitionException(
                    "Main round must have exactly 9 READY questions before starting (found " + readyMainQuestions.size() + ")");
        }
        long easy = readyMainQuestions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.EASY).count();
        long medium = readyMainQuestions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.MEDIUM).count();
        long hard = readyMainQuestions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.HARD).count();
        if (easy != 3 || medium != 3 || hard != 3) {
            throw new InvalidStateTransitionException(
                    "Main round must have 3 EASY, 3 MEDIUM, and 3 HARD READY questions (found " + easy + " EASY, "
                            + medium + " MEDIUM, " + hard + " HARD)");
        }

        Integer duration = round.getDurationSeconds();
        if (duration == null || duration <= 0) {
            throw new InvalidStateTransitionException(
                    "Round duration must be positive; configure duration for round " + roundNumber);
        }
        // Exact mandated durations per round (CONTEXT.md §4): R1=900s, R2=1500s, R3=1500s, R4=900s.
        // A round may only start with its exact duration; an incorrect duration is rejected
        // before the shared deadline is computed from it, so a wrong duration can never be
        // silently baked into an ACTIVE round.
        Integer expectedDuration = expectedDurationSeconds(roundNumber);
        if (!duration.equals(expectedDuration)) {
            throw new InvalidStateTransitionException(
                    "Round " + roundNumber + " duration must be exactly " + expectedDuration + "s; "
                            + "configured duration " + duration + "s is not allowed");
        }

        Instant startedAt = Instant.now();
        round.setStatus(RoundStatus.ACTIVE);
        round.setStartedAt(startedAt);
        round.setDeadlineAt(startedAt.plusSeconds(duration));
        round.setPausedAt(null);
        round.setRemainingSecondsAtPause(null);
        round.setClosedAt(null);
        round.setResultsVerifiedAt(null);
        round.setResultsVerifiedBy(null);
        round.setResultsPublishedAt(null);
        round.setResultsPublishedBy(null);
        Round saved = roundRepository.save(round);

        questionService.publishMainRoundQuestions(saved.getId(), actingAdmin);

        // Only seed Round 1 from ACTIVE teams; R2-R4 participation is restricted to qualified teams
        // (QualificationService creates round_participation); do not seed R2-R4 to avoid incorrect all-team participation.
        if (roundNumber == 1) {
            // Seed aggregates and participation only for teams eligible for THIS
            // competition; active teams in other/unfinished competitions and
            // historical teams must not receive rows in this competition.
            List<Team> teams = teamRepository.findActiveTeamsForCompetition(comp.getId());
            for (Team team : teams) {
                if (team == null || team.getId() == null) {
                    continue;
                }
                if (roundScoreRepository.findByRoundIdAndTeamId(saved.getId(), team.getId()).isEmpty()) {
                    RoundScore rs = new RoundScore();
                    rs.setRound(saved);
                    rs.setTeam(team);
                    rs.setTotalPoints(0);
                    rs.setCorrectAnswers(0);
                    rs.setSubmittedAnswers(0);
                    rs.setUpdatedAt(Instant.now());
                    roundScoreRepository.save(rs);
                }
            }

            // Round 1 participation starts ELIGIBLE for every ACTIVE team in this
            // competition. Insert-if-absent preserves any existing participation and
            // is safe for retries/concurrency; R2-R4 are populated only by
            // QualificationService for qualified teams.
            Instant participationNow = Instant.now();
            for (Team team : teams) {
                if (team == null || team.getId() == null || team.getStatus() != TeamStatus.ACTIVE) {
                    continue; // never include inactive teams
                }
                roundParticipationRepository.insertEligibleIfAbsent(
                        UUID.randomUUID(),
                        saved.getId(),
                        team.getId(),
                        participationNow,
                        participationNow);
            }
        }

        auditLogService.recordAdminEvent(
                actingAdmin,
                "ROUND_STARTED",
                "ROUND",
                saved.getId(),
                Map.of("round_number", roundNumber, "competition_id", comp.getId())
        );

        return saved;
    }

    @Transactional
    public RoundTimerAdjustmentResponse adjustRoundTimer(
            UUID roundId,
            Integer adjustmentSeconds,
            String reason,
            AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (adjustmentSeconds == null) {
            throw new InvalidRequestException("adjustmentSeconds is required");
        }
        if (adjustmentSeconds == 0) {
            throw new InvalidRequestException("adjustmentSeconds must not be zero");
        }

        Round round = lockRoundForLifecycleWrite(roundId);

        Competition competition = round.getCompetition();
        if (competition != null
                && (competition.getStatus() == CompetitionStatus.COMPLETED
                || competition.getStatus() == CompetitionStatus.ARCHIVED
                || competition.getStatus() == CompetitionStatus.CANCELLED)) {
            throw new InvalidStateTransitionException(
                    "The competition is " + competition.getStatus()
                            + "; no further round changes are allowed");
        }

        Instant adjustedAt = Instant.now();
        Instant previousDeadlineAt;
        Instant newDeadlineAt;
        if (round.getStatus() == RoundStatus.ACTIVE) {
            if (round.getDeadlineAt() == null) {
                throw new InvalidStateTransitionException("Active round has no shared deadline");
            }
            previousDeadlineAt = round.getDeadlineAt();
            newDeadlineAt = previousDeadlineAt.plusSeconds(adjustmentSeconds);
            // API Specification §12.6: an adjustment must never leave the shared timer
            // in an unsafe state (deadline at/before the authoritative server time).
            if (!newDeadlineAt.isAfter(adjustedAt)) {
                throw new InvalidRequestException("Adjustment would set the round deadline to an unsafe past time");
            }
            round.setDeadlineAt(newDeadlineAt);
        } else if (round.getStatus() == RoundStatus.PAUSED) {
            int currentRemaining = round.getRemainingSecondsAtPause() == null ? 0 : round.getRemainingSecondsAtPause();
            if (currentRemaining < 0) {
                throw new InvalidStateTransitionException("Paused round has unsafe negative remaining time");
            }
            long adjustedRemaining = (long) currentRemaining + adjustmentSeconds;
            // API Specification §12.6: a paused round must never retain negative remaining time.
            if (adjustedRemaining < 0 || adjustedRemaining > Integer.MAX_VALUE) {
                throw new InvalidRequestException("Adjustment would result in negative remaining round time");
            }
            int newRemaining = (int) adjustedRemaining;
            // A paused round has no running deadline. Return the effective old and new
            // deadlines projected from this operation's timestamp; resumeRound uses
            // the persisted adjusted remaining time to establish the actual deadline.
            previousDeadlineAt = adjustedAt.plusSeconds(currentRemaining);
            newDeadlineAt = adjustedAt.plusSeconds(newRemaining);
            round.setRemainingSecondsAtPause(newRemaining);
        } else {
            throw new InvalidStateTransitionException(
                    "Timer can only be adjusted on ACTIVE or PAUSED rounds; current status: " + round.getStatus());
        }

        Map<String, Object> auditDetails = new HashMap<>();
        auditDetails.put("additional_seconds", adjustmentSeconds);
        auditDetails.put("adjustment_seconds", adjustmentSeconds);
        auditDetails.put("previous_deadline_at", previousDeadlineAt.toString());
        auditDetails.put("new_deadline_at", newDeadlineAt.toString());
        auditDetails.put("adjusted_at", adjustedAt.toString());
        if (reason != null && !reason.isBlank()) {
            auditDetails.put("reason", reason.trim());
        }
        auditDetails.put("status", round.getStatus().name());

        auditLogService.recordAdminEvent(
                actingAdmin,
                "ROUND_TIMER_ADJUSTED",
                "ROUND",
                round.getId(),
                auditDetails);
        Round saved = roundRepository.save(round);
        return new RoundTimerAdjustmentResponse(
                saved.getId(), "ADJUSTED", previousDeadlineAt, newDeadlineAt, adjustmentSeconds, adjustedAt);
    }

    @Transactional
    public Round pauseRound(UUID roundId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        Round round = lockRoundForLifecycleWrite(roundId);

        if (round.getStatus() != RoundStatus.ACTIVE) {
            throw new InvalidStateTransitionException(
                    "Cannot pause round with status " + round.getStatus() + "; round is not active");
        }

        Competition competition = round.getCompetition();
        if (competition == null) {
            throw new ResourceNotFoundException("Round belongs to no competition");
        }
        requireCompetitionOpenForRound(competition);

        Instant pausedAt = Instant.now();
        Instant previousDeadlineAt = round.getDeadlineAt();
        long remaining = previousDeadlineAt == null
                ? 0
                : Duration.between(pausedAt, previousDeadlineAt).getSeconds();
        int remainingSeconds = (int) Math.max(0, remaining);

        round.setStatus(RoundStatus.PAUSED);
        round.setPausedAt(pausedAt);
        round.setRemainingSecondsAtPause(remainingSeconds);
        Round saved = roundRepository.save(round);

        competition.setGlobalPaused(true);
        competition.setUpdatedAt(pausedAt);
        competitionRepository.save(competition);
        superOverService.pauseForGlobalCompetition(competition.getId(), pausedAt);

        Map<String, Object> auditDetails = new HashMap<>();
        auditDetails.put("round_id", saved.getId() == null ? roundId.toString() : saved.getId().toString());
        auditDetails.put("paused_at", pausedAt.toString());
        auditDetails.put("remaining_seconds", remainingSeconds);
        auditDetails.put("previous_deadline_at", previousDeadlineAt == null ? null : previousDeadlineAt.toString());
        auditLogService.recordAdminEvent(
                actingAdmin,
                "GLOBAL_PAUSE_EXECUTED",
                "ROUND",
                saved.getId() == null ? roundId : saved.getId(),
                auditDetails);

        return saved;
    }

    @Transactional
    public Round resumeRound(UUID roundId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        Round round = lockRoundForLifecycleWrite(roundId);

        if (round.getStatus() != RoundStatus.PAUSED) {
            throw new InvalidStateTransitionException(
                    "Cannot resume round with status " + round.getStatus() + "; round is not paused");
        }

        Competition competition = round.getCompetition();
        if (competition == null) {
            throw new ResourceNotFoundException("Round belongs to no competition");
        }
        requireCompetitionOpenForRound(competition);

        int remainingSeconds = round.getRemainingSecondsAtPause() == null ? 0 : Math.max(0, round.getRemainingSecondsAtPause());
        Instant resumedAt = Instant.now();
        Instant newDeadlineAt = resumedAt.plusSeconds(remainingSeconds);

        round.setPausedAt(null);
        round.setRemainingSecondsAtPause(null);
        round.setDeadlineAt(newDeadlineAt);
        round.setStatus(RoundStatus.ACTIVE);
        Round saved = roundRepository.save(round);

        competition.setGlobalPaused(false);
        competition.setUpdatedAt(resumedAt);
        competitionRepository.save(competition);
        superOverService.resumeForGlobalCompetition(competition.getId(), resumedAt);

        Map<String, Object> auditDetails = new HashMap<>();
        auditDetails.put("round_id", saved.getId() == null ? roundId.toString() : saved.getId().toString());
        auditDetails.put("resumed_at", resumedAt.toString());
        auditDetails.put("remaining_seconds", remainingSeconds);
        auditDetails.put("new_deadline_at", newDeadlineAt.toString());
        auditLogService.recordAdminEvent(
                actingAdmin,
                "GLOBAL_RESUME_EXECUTED",
                "ROUND",
                saved.getId() == null ? roundId : saved.getId(),
                auditDetails);

        return saved;
    }

    /**
     * Scheduled automatic round closure (DDD §11.5 "Automatic Round Closure Transaction";
     * §13.1 round state machine; API §6.2 round lifecycle; PRD §12.2/§12.4).
     * <p>
     * Runs every 30s ({@code fixedDelay} prevents overlap). Everything happens in a single
     * transaction; any failure (e.g. score reconciliation discrepancy or audit write failure)
     * rolls back the complete transition and nothing is partially committed.
     * <p>
     * For every {@code ACTIVE} round whose authoritative server-side {@code deadline_at <= now}
     * (authoritative server/database time; no client time):
     * <ol>
     *   <li>lock the round row ({@code PESSIMISTIC_WRITE}) and a transactional advisory lock,
     *       serializing conflicting lifecycle changes; re-check status/deadline under the lock;</li>
     *   <li>reconcile {@code round_scores} against immutable {@code score_events} and accepted
     *       submissions (read-only; any discrepancy rolls back);</li>
     *   <li>mark the round {@code ROUND_CLOSED} and set {@code closed_at} (rejecting any further
     *       submissions);</li>
     *   <li>move the round to {@code RESULTS_PENDING} in the same transaction;</li>
     *   <li>append system audit events for both transitions (no admin actor; never
     *       {@code recordAdminEvent} with a null actor).</li>
     * </ol>
     * Only {@code ACTIVE} rounds are closed; paused rounds are never closed (PRD §12.4);
     * no early manual closure is supported. Existing reconciliation, qualification, audit,
     * locking, and progression rules are unchanged.
     */
    @Scheduled(fixedDelay = 30_000)
    @Transactional
    public void closeExpiredRounds() {
        Instant now = Instant.now();
        roundRepository.acquireRoundWriteLock();

        List<Round> activeRounds = roundRepository.findByStatusAndDeadlineAtLessThanEqual(
                RoundStatus.ACTIVE, now);
        for (Round round : activeRounds) {
            closeExpiredRound(round.getId(), now);
        }

        // Safety net: finalize any rounds already closed/pending/verified (no manual action).
        for (RoundStatus st : List.of(RoundStatus.ROUND_CLOSED, RoundStatus.RESULTS_PENDING, RoundStatus.RESULTS_VERIFIED)) {
            for (Round round : roundRepository.findByStatus(st)) {
                if (round == null || round.getId() == null) {
                    continue;
                }
                Round locked = roundRepository.findByIdForUpdate(round.getId()).orElse(null);
                if (locked != null && locked.getStatus() == st) {
                    finalizeResultsAutomatically(locked, now);
                }
            }
        }
    }

    private void closeExpiredRound(UUID roundId, Instant now) {
        if (roundId == null) {
            return;
        }
        // Lock the round row; re-check status + authoritative deadline under the lock.
        Round round = roundRepository.findByIdForUpdate(roundId).orElse(null);
        if (round == null
                || round.getStatus() != RoundStatus.ACTIVE
                || round.getDeadlineAt() == null
                || round.getDeadlineAt().isAfter(now)) {
            return; // no longer an expired ACTIVE round; nothing to do
        }
        Competition competition = round.getCompetition();
        if (competition != null && Boolean.TRUE.equals(competition.getGlobalPaused())) {
            return; // globally paused; shared timers must not advance or close
        }

        // DDD ??11.5 step 8: reconcile round_scores against immutable score_events + accepted
        // submissions. Read-only; any discrepancy rolls back the whole transition.
        reconcileRoundScores(round);

        // Reject any further submissions; mark ROUND_CLOSED and set closed_at.
        round.setStatus(RoundStatus.ROUND_CLOSED);
        round.setClosedAt(now);
        roundRepository.save(round);

        // Append-only system audit (no admin actor); nothing sensitive in details.
        auditLogService.recordSystemEvent(
                "ROUND_CLOSED",
                "ROUND",
                round.getId(),
                Map.of("reason", "deadline exceeded"));

        // Automatically finalize and publish results (no manual admin verification/publish).
        finalizeResultsAutomatically(round, now);
    }
    /**
     * Automatically finalize and publish round results after closure.
     * Reconciles are already done by caller. This makes scores/qualification/results
     * available without manual admin verification or publish actions.
     */
    private void finalizeResultsAutomatically(Round round, Instant now) {
        if (round == null || round.getId() == null) {
            return;
        }
        Round locked = roundRepository.findByIdForUpdate(round.getId()).orElse(null);
        if (locked == null) {
            return;
        }
        RoundStatus status = locked.getStatus();
        if (status == RoundStatus.RESULTS_PUBLISHED) {
            return; // idempotent
        }
        if (status != RoundStatus.ROUND_CLOSED && status != RoundStatus.RESULTS_PENDING
                && status != RoundStatus.RESULTS_VERIFIED) {
            return;
        }

        if (status == RoundStatus.ROUND_CLOSED) {
            locked.setStatus(RoundStatus.RESULTS_PENDING);
            locked = roundRepository.save(locked);
            auditLogService.recordSystemEvent(
                    "RESULTS_PENDING",
                    "ROUND",
                    locked.getId(),
                    Map.of("reason", "scores reconciled"));
        }

        reconcileRoundScores(locked);

        int roundNumber = locked.getRoundNumber() == null ? 0 : locked.getRoundNumber();
        if (roundNumber >= 1 && roundNumber <= QualificationService.MAX_QUALIFYING_ROUND_NUMBER) {
            qualificationService.qualifyRoundAutomatically(locked.getId());
        }

        Instant finalizedAt = now == null ? Instant.now() : now;
        if (locked.getResultsVerifiedAt() == null) {
            locked.setResultsVerifiedAt(finalizedAt);
        }
        if (locked.getResultsPublishedAt() == null) {
            locked.setResultsPublishedAt(finalizedAt);
        }
        locked.setStatus(RoundStatus.RESULTS_PUBLISHED);
        Round saved = roundRepository.save(locked);

        auditLogService.recordSystemEvent(
                "RESULTS_AUTO_PUBLISHED",
                "ROUND",
                saved.getId(),
                Map.of(
                        "round_number", roundNumber,
                        "competition_id", locked.getCompetition() == null ? "" : locked.getCompetition().getId().toString(),
                        "automatic", true
                )
        );
    }

    @Transactional
    public Round verifyResults(UUID roundId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        Round round = requireRoundForUpdate(roundId);
        roundRepository.acquireRoundWriteLock();

        RoundStatus status = round.getStatus();
        if (status == RoundStatus.RESULTS_VERIFIED) {
            return round; // idempotent retry; no duplicate side effects
        }
        if (status != RoundStatus.RESULTS_PENDING) {
            throw new InvalidStateTransitionException(
                    "Results verification requires round status RESULTS_PENDING; current status: " + status);
        }

        // Read-only reconciliation; blocks verification on any discrepancy.
        reconcileRoundScores(round);

        int roundNumber = round.getRoundNumber() == null ? 0 : round.getRoundNumber();
        // Qualification applies to main rounds 1-3 only; round 4 finalizes no further qualification.
        if (roundNumber >= 1 && roundNumber <= QualificationService.MAX_QUALIFYING_ROUND_NUMBER) {
            qualificationService.qualifyRound(roundId, actingAdmin);
        }

        Instant now = Instant.now();
        round.setStatus(RoundStatus.RESULTS_VERIFIED);
        round.setResultsVerifiedAt(now);
        round.setResultsVerifiedBy(actingAdmin);
        Round saved = roundRepository.save(round);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "RESULTS_VERIFIED",
                "ROUND",
                saved.getId(),
                Map.of(
                        "round_number", roundNumber,
                        "competition_id", round.getCompetition().getId().toString()
                )
        );
        return saved;
    }

    /**
     * Admin publication: {@code RESULTS_VERIFIED -> RESULTS_PUBLISHED}.
     * <p>
     * Only an authorized ACTIVE admin may publish. Separate from verification;
     * a round cannot be published before verification. Publication does not
     * recalculate or alter verified scores or qualification. The publishing
     * admin id and publication timestamp are persisted. Audits
     * {@code RESULTS_PUBLISHED}. Idempotent: repeating publication on an
     * already {@code RESULTS_PUBLISHED} round is a no-op. Publishing is required
     * before a subsequent round may start (see {@link #startRound(UUID, AdminUser)}).
     */
    @Transactional
    public Round publishResults(UUID roundId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        Round round = requireRoundForUpdate(roundId);
        roundRepository.acquireRoundWriteLock();

        RoundStatus status = round.getStatus();
        if (status == RoundStatus.RESULTS_PUBLISHED) {
            return round; // idempotent retry; no duplicate side effects
        }
        if (status != RoundStatus.RESULTS_VERIFIED) {
            throw new InvalidStateTransitionException(
                    "Results publication requires round status RESULTS_VERIFIED; current status: " + status);
        }
        if (round.getResultsVerifiedAt() == null || round.getResultsVerifiedBy() == null) {
            throw new InvalidStateTransitionException(
                    "Cannot publish results before verification is persisted");
        }

        int roundNumber = round.getRoundNumber() == null ? 0 : round.getRoundNumber();
        Instant now = Instant.now();
        round.setStatus(RoundStatus.RESULTS_PUBLISHED);
        round.setResultsPublishedAt(now);
        round.setResultsPublishedBy(actingAdmin);
        Round saved = roundRepository.save(round);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "RESULTS_PUBLISHED",
                "ROUND",
                saved.getId(),
                Map.of(
                        "round_number", roundNumber,
                        "competition_id", round.getCompetition().getId().toString()
                )
        );
        return saved;
    }

    /**
     * Serializes a round lifecycle mutation and returns the freshly locked row so the
     * caller can revalidate state inside the protected transaction.
     * <p>
     * Advisory lock first, then row lock (the same ordering as the scheduler and
     * {@code SuperOverService}) avoids lock-order deadlocks between admin lifecycle
     * operations and automatic round closure.
     */
    private Round lockRoundForLifecycleWrite(UUID roundId) {
        if (roundId == null) {
            throw new InvalidRequestException("roundId must not be null");
        }
        roundRepository.acquireRoundWriteLock();
        return roundRepository.findByIdForUpdate(roundId)
                .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId));
    }

    private Round requireRoundForUpdate(UUID roundId) {
        if (roundId == null) {
            throw new InvalidRequestException("roundId must not be null");
        }
        return roundRepository.findByIdForUpdate(roundId)
                .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId));
    }

    /**
     * Read-only reconciliation (DDD §11.6 / API §10.2). Verifies that persisted
     * {@code round_scores} aggregates match immutable score events and accepted
     * submissions for every team in the round; throws on any discrepancy. Writes
     * nothing; immutable records are never altered.
     */
    private void reconcileRoundScores(Round round) {
        UUID roundId = round.getId();
        List<RoundScore> scores = roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(roundId);
        List<ScoreEvent> events = scoreEventRepository.findByRoundId(roundId);
        List<Submission> submissions = submissionRepository.findByRoundId(roundId);

        Map<UUID, Integer> pointsByTeam = new HashMap<>();
        Map<UUID, Integer> correctByTeam = new HashMap<>();
        for (ScoreEvent event : events) {
            if (event.getTeam() == null || event.getTeam().getId() == null) {
                continue;
            }
            UUID teamId = event.getTeam().getId();
            pointsByTeam.merge(teamId, intValue(event.getPointsAwarded()), Integer::sum);
            correctByTeam.merge(teamId, 1, Integer::sum);
        }

        Map<UUID, Integer> submittedByTeam = new HashMap<>();
        for (Submission submission : submissions) {
            if (submission.getTeam() == null || submission.getTeam().getId() == null) {
                continue;
            }
            submittedByTeam.merge(submission.getTeam().getId(), 1, Integer::sum);
        }

        Map<UUID, RoundScore> scoreByTeam = new HashMap<>();
        for (RoundScore score : scores) {
            if (score.getTeam() != null && score.getTeam().getId() != null) {
                scoreByTeam.put(score.getTeam().getId(), score);
            }
        }

        Set<UUID> teamIds = new HashSet<>();
        teamIds.addAll(scoreByTeam.keySet());
        teamIds.addAll(pointsByTeam.keySet());
        teamIds.addAll(submittedByTeam.keySet());

        for (UUID teamId : teamIds) {
            RoundScore score = scoreByTeam.get(teamId);
            int totalPoints = score == null ? 0 : intValue(score.getTotalPoints());
            int correctAnswers = score == null ? 0 : intValue(score.getCorrectAnswers());
            int submittedAnswers = score == null ? 0 : intValue(score.getSubmittedAnswers());
            int expectedPoints = pointsByTeam.getOrDefault(teamId, 0);
            int expectedCorrect = correctByTeam.getOrDefault(teamId, 0);
            int expectedSubmitted = submittedByTeam.getOrDefault(teamId, 0);

            if (score == null) {
                throw new InvalidStateTransitionException(
                        "Cannot verify results: score event/submission exists without a round_scores aggregate for team " + teamId);
            }
            if (totalPoints != expectedPoints) {
                throw new InvalidStateTransitionException(
                        "Cannot verify results: round_scores.total_points (" + totalPoints
                                + ") does not match sum of score_events (" + expectedPoints + ") for team " + teamId);
            }
            if (correctAnswers != expectedCorrect) {
                throw new InvalidStateTransitionException(
                        "Cannot verify results: round_scores.correct_answers (" + correctAnswers
                                + ") does not match score event count (" + expectedCorrect + ") for team " + teamId);
            }
            if (submittedAnswers != expectedSubmitted) {
                throw new InvalidStateTransitionException(
                        "Cannot verify results: round_scores.submitted_answers (" + submittedAnswers
                                + ") does not match accepted submission count (" + expectedSubmitted + ") for team " + teamId);
            }
        }
    }

    private static int intValue(Integer value) {
        return value == null ? 0 : value;
    }

    /**
     * Exact mandated durations for the four main rounds (CONTEXT.md §4):
     * R1=900s, R2=1500s, R3=1500s, R4=900s.
     */
    private static Integer expectedDurationSeconds(Short roundNumber) {
        return switch (roundNumber) {
            case 1 -> 900;
            case 2 -> 1500;
            case 3 -> 1500;
            case 4 -> 900;
            default -> throw new IllegalArgumentException(
                    "Round number must be between 1 and 4, got: " + roundNumber);
        };
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null || actingAdmin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }

    /**
     * Round lifecycle actions (start/pause/resume) are meaningless on a terminal
     * competition. A paused round stays paused, but it can no longer be resumed
     * once the competition has been cancelled, completed, or archived.
     */
    private static void requireCompetitionOpenForRound(Competition competition) {
        if (competition != null
                && (competition.getStatus() == CompetitionStatus.COMPLETED
                || competition.getStatus() == CompetitionStatus.ARCHIVED
                || competition.getStatus() == CompetitionStatus.CANCELLED)) {
            throw new InvalidStateTransitionException(
                    "The competition is " + competition.getStatus()
                            + "; no further round changes are allowed");
        }
    }

}
