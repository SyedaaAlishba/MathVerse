package com.mathverse.superover;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ConflictException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.competition.Competition;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.competition.CompetitionRepository;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionStatus;
import com.mathverse.question.TeamQuestionView;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.submission.Submission;
import com.mathverse.submission.SubmissionRepository;
import com.mathverse.submission.SubmissionResult;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Super Over execution and winner determination (PRD §11.3–11.5; DDD §6.1–6.4, §11.7–11.9,
 * §12, §13.2; API §14; schema V9 + V14 + V17).
 *
 * <p>Rules enforced:
 * <ul>
 *   <li>A Super Over may be created only after <b>Round 4 results are verified</b>
 *       (round 4 of a competition is {@code RESULTS_VERIFIED} or {@code RESULTS_PUBLISHED};
 *       API §14.1 / DDD §11.7.1) and a <b>verified tie exists at the maximum normal
 *       (cumulative main-competition) score</b> — "winning position". A tie at any lower
 *       position never triggers Super Over.</li>
 *   <li>Only the <b>tied eligible teams</b> are inserted as participants: {@code ACTIVE}
 *       teams participating in Round 4 whose cumulative main-competition points
 *       ({@code SUM(round_scores.total_points)} across rounds 1–4 of the same competition;
 *       missing rows = 0) equal the maximum. Only those teams may submit.</li>
 *   <li><b>Five prepared Hard MCQs</b> (scope {@code SUPER_OVER}, {@code HARD}, 0 normal
 *       points, four options, exactly one correct key) are prepared; an authorized ACTIVE
 *       Admin publishes one or two; no sixth question is ever created.</li>
 *   <li>No Super Over points are added to normal scores; no {@code score_events} are
 *       created; no {@code round_scores} are read-modified-written; <b>normal scores and
 *       leaderboard are never modified</b>. Submissions are append-only.</li>
 *   <li>All selected questions share one server deadline. Submissions are accepted only
 *       from participants before it (server time, never client time); one accepted answer
 *       per team per question; duplicates are never double-counted (append-only + DB
 *       unique {@code uq_submissions_team_question}).</li>
 *   <li><b>Winner determination</b> (after the shared deadline, serialized with row and
 *       advisory locks; authoritative server timestamps at microsecond precision): count
 *       correctly answered published Super Over questions per team; highest count wins;
 *       equal counts choose the unique team with the earliest server-authoritative
 *       {@code acceptedAt} of a correct submission. Incorrect and post-deadline submissions
 *       do not count; attempting every published question is not required. Nothing is
 *       decided by request-processing completion order.</li>
 *   <li>If no correct submission exists or deciding timestamps are exactly tied, status
 *       becomes {@code UNRESOLVED}; <b>no automatic winner</b>; an authorized ACTIVE
 *       Admin resolves it with mandatory note + audit.</li>
 *   <li><b>Duplicate execution / invalid transitions / concurrency</b> are prevented:
 *       one tie break per competition ({@code uq_tie_breaks_competition}); a slot cannot
 *       be started twice; terminal states cannot be re-entered; everything is
 *       {@code @Transactional} with {@code PESSIMISTIC_WRITE} + transactional advisory
 *       locks; audit is append-only; nothing is partially committed.</li>
 * </ul>
 */
@Service
public class SuperOverService {

    /** Prepared question bank size. */
    public static final int SUPER_OVER_QUESTION_COUNT = 5;
    /** Super Over is evaluated only after Round 4. */
    public static final int SUPER_OVER_AFTER_ROUND = 4;
    /** Correct answers award isolated Super Over points, never normal-round points. */
    public static final int SUPER_OVER_POINTS_AWARDED = 100;

    // Append-only audit actions (DDD §7). No secrets/answer keys in details.
    public static final String AUDIT_SUPER_OVER_CREATED = "SUPER_OVER_CREATED";
    public static final String AUDIT_SUPER_OVER_STARTED = "SUPER_OVER_STARTED";
    public static final String AUDIT_SUPER_OVER_QUESTION_STARTED = "SUPER_OVER_QUESTION_STARTED";
    public static final String AUDIT_SUPER_OVER_PAUSED = "SUPER_OVER_PAUSED";
    public static final String AUDIT_SUPER_OVER_RESUMED = "SUPER_OVER_RESUMED";
    public static final String AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED = "SUPER_OVER_PAUSE_CAUSE_RECOVERED";
    public static final String AUDIT_SUPER_OVER_COMPLETED = "SUPER_OVER_COMPLETED";
    public static final String AUDIT_SUPER_OVER_UNRESOLVED = "SUPER_OVER_UNRESOLVED";
    public static final String AUDIT_SUPER_OVER_RESOLVED = "SUPER_OVER_RESOLVED";
    public static final String AUDIT_ENTITY_TYPE = "TIE_BREAK";

    private final TieBreakRepository tieBreakRepository;
    private final TieBreakQuestionRepository tieBreakQuestionRepository;
    private final TieBreakParticipantRepository tieBreakParticipantRepository;
    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository questionOptionRepository;
    private final SubmissionRepository submissionRepository;
    private final RoundRepository roundRepository;
    private final RoundParticipationRepository roundParticipationRepository;
    private final RoundScoreRepository roundScoreRepository;
    private final TeamRepository teamRepository;
    private final CompetitionRepository competitionRepository;
    private final AuditLogService auditLogService;
    private final Clock clock;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    public SuperOverService(
            TieBreakRepository tieBreakRepository,
            TieBreakQuestionRepository tieBreakQuestionRepository,
            TieBreakParticipantRepository tieBreakParticipantRepository,
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            SubmissionRepository submissionRepository,
            RoundRepository roundRepository,
            RoundParticipationRepository roundParticipationRepository,
            RoundScoreRepository roundScoreRepository,
            TeamRepository teamRepository,
            CompetitionRepository competitionRepository,
            AuditLogService auditLogService
    ) {
        this(tieBreakRepository, tieBreakQuestionRepository, tieBreakParticipantRepository,
                questionRepository, questionOptionRepository, submissionRepository, roundRepository,
                roundParticipationRepository, roundScoreRepository, teamRepository, competitionRepository,
                auditLogService, Clock.systemUTC());
    }

    public SuperOverService(
            TieBreakRepository tieBreakRepository,
            TieBreakQuestionRepository tieBreakQuestionRepository,
            TieBreakParticipantRepository tieBreakParticipantRepository,
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            SubmissionRepository submissionRepository,
            RoundRepository roundRepository,
            RoundParticipationRepository roundParticipationRepository,
            RoundScoreRepository roundScoreRepository,
            TeamRepository teamRepository,
            CompetitionRepository competitionRepository,
            AuditLogService auditLogService,
            Clock clock
    ) {
        this.tieBreakRepository = Objects.requireNonNull(tieBreakRepository, "tieBreakRepository");
        this.tieBreakQuestionRepository = Objects.requireNonNull(tieBreakQuestionRepository, "tieBreakQuestionRepository");
        this.tieBreakParticipantRepository = Objects.requireNonNull(tieBreakParticipantRepository, "tieBreakParticipantRepository");
        this.questionRepository = Objects.requireNonNull(questionRepository, "questionRepository");
        this.questionOptionRepository = Objects.requireNonNull(questionOptionRepository, "questionOptionRepository");
        this.submissionRepository = Objects.requireNonNull(submissionRepository, "submissionRepository");
        this.roundRepository = Objects.requireNonNull(roundRepository, "roundRepository");
        this.roundParticipationRepository = Objects.requireNonNull(roundParticipationRepository, "roundParticipationRepository");
        this.roundScoreRepository = Objects.requireNonNull(roundScoreRepository, "roundScoreRepository");
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository");
        this.competitionRepository = Objects.requireNonNull(competitionRepository, "competitionRepository");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    // =====================================================================
    // Eligibility preview (admin read; nothing is enrolled automatically)
    // =====================================================================

    /**
     * Admin-only Super Over eligibility preview. Available only after Round 4
     * results are verified or published. Cumulative scores are summed across
     * Rounds 1–4 of the competition (missing score rows = 0); teams are
     * considered only if they are ACTIVE and ELIGIBLE in Round 4. Teams tied
     * at the maximum cumulative score are compared on Round 4 correct-answer
     * counts; only teams still tied after that comparison are returned as
     * Super Over eligible. Read-only; no participants are created; an
     * authorized ACTIVE Admin manually selects at least two eligible teams
     * when creating the Super Over, and creation validation is unchanged.
     * <p>
     * Reuses {@link #findVerifiedWinningPositionTie(UUID, UUID)}; no eligibility
     * logic is duplicated. Normal leaderboard and team APIs never expose
     * correct-answer counts; this projection is Admin-only.
     */
    @Transactional(readOnly = true)
    public SuperOverEligibilityView getSuperOverEligibility(UUID competitionId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (competitionId == null) {
            throw new InvalidRequestException("competitionId is required");
        }
        Competition competition = resolveCompetition(competitionId);
        UUID compId = competition.getId();

        Round round4 = requireVerifiedRound4(compId);
        WinningTie winningTie = findVerifiedWinningPositionTie(compId, round4.getId());

        List<SuperOverEligibilityTeamView> eligibleTeams = winningTie.tiedTeams().stream()
                .map(team -> new SuperOverEligibilityTeamView(
                        team.getId(),
                        team.getTeamName(),
                        winningTie.maxCumulativePoints(),
                        winningTie.round4CorrectAnswers()))
                .toList();

        Set<UUID> eligibleIds = winningTie.tiedTeams().stream().map(Team::getId).collect(java.util.stream.Collectors.toSet());
        List<SuperOverIneligibleTeamView> ineligibleTeams = winningTie.allCandidates().stream()
                .filter(c -> !eligibleIds.contains(c.teamId()))
                .map(c -> {
                    String reason;
                    if (c.cumulativeScore() < winningTie.maxCumulativePoints()) {
                        reason = "Below maximum cumulative score (" + c.cumulativeScore() + " < " + winningTie.maxCumulativePoints() + ")";
                    } else {
                        reason = "Lost Round 4 tiebreaker (" + c.round4CorrectAnswers() + " correct < " + winningTie.round4CorrectAnswers() + " needed)";
                    }
                    return new SuperOverIneligibleTeamView(
                            c.teamId(), c.teamName(), c.cumulativeScore(), c.round4CorrectAnswers(), reason);
                })
                .toList();

        return new SuperOverEligibilityView(
                compId,
                round4.getStatus(),
                winningTie.maxCumulativePoints(),
                winningTie.round4CorrectAnswers(),
                eligibleTeams,
                ineligibleTeams);
    }

    // =====================================================================
    // Creation (DDD §11.7 Super Over Creation Transaction; API §14.2)
    // =====================================================================

    /**
     * Create a Super Over for a verified winning-position tie. Single atomic transaction.
     * Authorized ACTIVE admin required. At most one Super Over per competition
     * ({@code uq_tie_breaks_competition}); concurrent/duplicate execution prevented with a
     * transactional advisory lock + re-check + DB unique backstop; nothing partially commits.
     */
    @Transactional
    public TieBreak createSuperOver(SuperOverCreationRequest request, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (request == null || request.competitionId() == null) {
            throw new InvalidRequestException("competitionId is required");
        }
        if (request.durationSeconds() == null || request.durationSeconds() <= 0) {
            throw new InvalidRequestException("durationSeconds must be positive");
        }
        if (request.participantTeamIds() == null || request.participantTeamIds().size() < 2
                || request.participantTeamIds().stream().anyMatch(Objects::isNull)
                || new HashSet<>(request.participantTeamIds()).size() != request.participantTeamIds().size()) {
            throw new InvalidRequestException("At least two distinct participantTeamIds are required");
        }

        Competition competition = resolveCompetition(request.competitionId());
        UUID compId = competition.getId();
        int durationSeconds = request.durationSeconds();

        if (competition.getStatus() == CompetitionStatus.COMPLETED
                || competition.getStatus() == CompetitionStatus.ARCHIVED
                || competition.getStatus() == CompetitionStatus.CANCELLED) {
            throw new InvalidStateTransitionException(
                    "A Super Over cannot be created for a " + competition.getStatus() + " competition");
        }

        // Serialize concurrent/duplicate creation for this competition.
        tieBreakRepository.acquireTieBreakCreationLock();

        // Duplicate-execution prevention: at most one Super Over per competition.
        List<TieBreak> existing = tieBreakRepository.findByCompetitionId(compId);
        if (existing != null && !existing.isEmpty()) {
            throw new InvalidStateTransitionException(
                    "A Super Over already exists for this competition; duplicate execution is not allowed");
        }

        // --- Eligibility: verified Round 4 + verified tie at winning position ------
        Round round4 = requireVerifiedRound4(compId);

        WinningTie winningTie = findVerifiedWinningPositionTie(compId, round4.getId());
        List<Team> tiedAfterRound4Count = winningTie.tiedTeams();
        if (tiedAfterRound4Count.size() < 2) {
            throw new InvalidStateTransitionException(
                    "Round 4 correct-answer comparison resolved the maximum-score tie");
        }
        Set<UUID> eligibleTiedIds = tiedAfterRound4Count.stream().map(Team::getId).collect(java.util.stream.Collectors.toSet());
        if (!eligibleTiedIds.containsAll(request.participantTeamIds())) {
            throw new InvalidRequestException("Selected participants must be eligible teams still tied after Round 4 comparison");
        }
        List<Team> participants = request.participantTeamIds().stream()
                .map(id -> tiedAfterRound4Count.stream().filter(team -> id.equals(team.getId())).findFirst().orElseThrow())
                .toList();

        // Five Hard questions are prepared separately; Admin publishes one or two.
        List<Question> allQuestions = questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER);
        List<Question> published = allQuestions.stream().filter(q -> q.getStatus() == QuestionStatus.PUBLISHED).toList();
        if (allQuestions.size() != SUPER_OVER_QUESTION_COUNT || published.isEmpty() || published.size() > 2) {
            throw new InvalidStateTransitionException("Prepare five Super Over questions and publish one or two before creation");
        }
        List<Question> selectedQuestions = orderPreparedQuestions(published);
        validatePreparedSuperOverQuestions(selectedQuestions);

        // No global question-uniqueness check here: a master Super Over question may be
        // reused in Super Overs belonging to different competitions. Duplicate assignment
        // within ONE Super Over is enforced by the database constraint
        // uq_tie_break_questions_tie_break_question (tie_break_id, question_id), and at
        // most one Super Over exists per competition (uq_tie_breaks_competition), so the
        // same question cannot collide within this fresh tie break. Historical assignments
        // in other competitions are preserved; no manual verification/publication workflow
        // is introduced.

        // --- Create tie break (READY; current_question_number = 0) -----------------
        Instant now = now();
        TieBreak tieBreak = new TieBreak();
        tieBreak.setCompetition(competition);
        tieBreak.setStatus(TieBreakStatus.READY);
        tieBreak.setCurrentQuestionNumber((short) 0);
        tieBreak.setCreatedAt(now);
        tieBreak.setUpdatedAt(now);
        TieBreak savedTieBreak = tieBreakRepository.save(tieBreak);

        // --- Only Admin-selected eligible tied teams are participants ---------------
        for (Team team : participants) {
            TieBreakParticipant participant = new TieBreakParticipant();
            participant.setTieBreak(savedTieBreak);
            participant.setTeam(team);
            participant.setCreatedAt(now);
            tieBreakParticipantRepository.save(participant);
        }

        // --- Selected one-or-two questions are available simultaneously ------------
        for (int i = 0; i < selectedQuestions.size(); i++) {
            TieBreakQuestion slot = new TieBreakQuestion();
            slot.setTieBreak(savedTieBreak);
            slot.setQuestion(selectedQuestions.get(i));
            slot.setQuestionNumber((short) (i + 1));
            slot.setDurationSeconds(durationSeconds);
            slot.setCreatedAt(now);
            tieBreakQuestionRepository.save(slot);
        }

        auditLogService.recordAdminEvent(
                actingAdmin,
                AUDIT_SUPER_OVER_CREATED,
                AUDIT_ENTITY_TYPE,
                savedTieBreak.getId(),
                Map.of(
                        "competition_id", compId.toString(),
                        "participants", participants.size(),
                        "questions", selectedQuestions.size(),
                        "duration_seconds", durationSeconds,
                        "max_cumulative_points", winningTie.maxCumulativePoints(),
                        "round4_correct_answers", winningTie.round4CorrectAnswers()
                )
        );
        return savedTieBreak;
    }

    // =====================================================================
    // Question activation (DDD §11.8; API §14.2 start-question)
    // =====================================================================

    /**
     * Start the current Super Over question: shared start + shared deadline for all tied
     * teams. Authorized ACTIVE admin. Locks the tie break ({@code PESSIMISTIC_WRITE} +
     * advisory). Rejects invalid transitions and duplicate execution (a slot cannot be
     * started twice; terminal states cannot be re-entered). Before starting the next
     * slot, the currently active slot is settled if its shared deadline has passed
     * (no winner → advance; unique earliest correct → COMPLETED; exhausted → UNRESOLVED).
     */
    @Transactional
    public TieBreak startQuestion(UUID tieBreakId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        // Advisory first, then row lock (consistent ordering avoids deadlock).
        tieBreakRepository.acquireTieBreakWriteLock();
        TieBreak tieBreak = requireTieBreakForUpdate(tieBreakId);

        if (tieBreak.getStatus() != TieBreakStatus.READY) {
            throw new InvalidStateTransitionException("Super Over can only be manually started from READY");
        }
        Competition competition = tieBreak.getCompetition();
        if (competition != null && Boolean.TRUE.equals(competition.getGlobalPaused())) {
            throw new InvalidStateTransitionException("Super Over cannot start while the competition is globally paused");
        }
        List<TieBreakQuestion> selected = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        if (selected.isEmpty() || selected.size() > 2) {
            throw new InvalidStateTransitionException("Super Over must have one or two selected questions");
        }
        int durationSeconds = selected.get(0).getDurationSeconds();
        Instant startedAt = now();
        Instant deadlineAt = startedAt.plusSeconds(durationSeconds);
        for (TieBreakQuestion slot : selected) {
            if (slot.getStartedAt() != null || slot.getClosedAt() != null
                    || !Integer.valueOf(durationSeconds).equals(slot.getDurationSeconds())) {
                throw new InvalidStateTransitionException("Selected questions must share one unused overall timer");
            }
            slot.setStartedAt(startedAt);
            slot.setDeadlineAt(deadlineAt);
            tieBreakQuestionRepository.save(slot);
        }

        tieBreak.setCurrentQuestionNumber((short) 1); // satisfies legacy ACTIVE-state constraint; questions are simultaneous
        tieBreak.setStatus(TieBreakStatus.ACTIVE);
        tieBreak.setStartedAt(startedAt);
        tieBreak.setDeadlineAt(deadlineAt);
        tieBreak.setUpdatedAt(startedAt);
        TieBreak saved = tieBreakRepository.save(tieBreak);

        auditLogService.recordAdminEvent(
                actingAdmin, AUDIT_SUPER_OVER_STARTED, AUDIT_ENTITY_TYPE, saved.getId(),
                Map.of(
                        "competition_id", saved.getCompetition().getId().toString(),
                        "started_at", startedAt.toString(),
                        "deadline_at", deadlineAt.toString(),
                        "duration_seconds", durationSeconds,
                        "question_count", selected.size()
                ));
        return saved;
    }

    // =====================================================================
    // Independent Super Over pause / resume (Admin only; shared timer)
    // =====================================================================

    /**
     * Freeze only this Super Over. The shared remaining time is preserved; no
     * competition-wide or Round 1–4 pause state is changed. Team submissions are
     * rejected while the Super Over status is PAUSED.
     */
    @Transactional
    public TieBreak pauseSuperOver(UUID tieBreakId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        tieBreakRepository.acquireTieBreakWriteLock();
        TieBreak tieBreak = requireTieBreakForUpdate(tieBreakId);

        if (tieBreak.getStatus() != TieBreakStatus.ACTIVE) {
            throw new InvalidStateTransitionException(
                    "Super Over can only be paused from ACTIVE; current status: " + tieBreak.getStatus());
        }

        Instant pausedAt = now();
        Instant previousDeadlineAt = tieBreak.getDeadlineAt();
        long remaining = previousDeadlineAt == null
                ? 0
                : Math.max(0, java.time.Duration.between(pausedAt, previousDeadlineAt).getSeconds());
        int remainingSeconds = (int) Math.min(Integer.MAX_VALUE, remaining);

        tieBreak.setStatus(TieBreakStatus.PAUSED);
        tieBreak.setPausedAt(pausedAt);
        tieBreak.setRemainingSecondsAtPause(remainingSeconds);
        tieBreak.setPauseCause(PauseCause.INDEPENDENT);
        tieBreak.setUpdatedAt(pausedAt);
        TieBreak saved = tieBreakRepository.save(tieBreak);

        auditLogService.recordAdminEvent(
                actingAdmin,
                AUDIT_SUPER_OVER_PAUSED,
                AUDIT_ENTITY_TYPE,
                saved.getId(),
                Map.of(
                        "competition_id", saved.getCompetition().getId().toString(),
                        "paused_at", pausedAt.toString(),
                        "remaining_seconds", remainingSeconds
                ));
        return saved;
    }

    /** Resume only this Super Over, restoring one shared deadline from preserved remaining time. */
    @Transactional
    public TieBreak resumeSuperOver(UUID tieBreakId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        tieBreakRepository.acquireTieBreakWriteLock();
        TieBreak tieBreak = requireTieBreakForUpdate(tieBreakId);

        if (tieBreak.getStatus() != TieBreakStatus.PAUSED) {
            throw new InvalidStateTransitionException(
                    "Super Over can only be resumed from PAUSED; current status: " + tieBreak.getStatus());
        }

        Competition competition = tieBreak.getCompetition();
        if (competition != null && Boolean.TRUE.equals(competition.getGlobalPaused())) {
            throw new InvalidStateTransitionException(
                    "Super Over cannot be resumed independently while the competition is globally paused");
        }

        PauseCause pauseCause = tieBreak.getPauseCause();
        if (pauseCause == null) {
            // Legacy pre-V26 record: never guess the cause or resume automatically.
            // An authorized Admin must classify the pause through the recovery action first.
            throw new InvalidStateTransitionException(
                    "Super Over pause cause is unresolved; recover the legacy pause cause before resuming");
        }
        if (pauseCause != PauseCause.INDEPENDENT) {
            throw new InvalidStateTransitionException(
                    "Super Over cannot be independently resumed; pause cause: " + pauseCause);
        }

        return resumePausedTieBreakLocked(tieBreak, actingAdmin, now());
    }

    /**
     * Resume a PAUSED tie break whose resume preconditions have already been checked by the
     * caller. The caller must hold both the Super Over advisory lock and the tie break row
     * lock; this keeps the state change, slot deadlines, and audit record atomic.
     */
    private TieBreak resumePausedTieBreakLocked(TieBreak tieBreak, AdminUser actingAdmin, Instant resumedAt) {
        int remainingSeconds = tieBreak.getRemainingSecondsAtPause() == null
                ? 0 : Math.max(0, tieBreak.getRemainingSecondsAtPause());
        Instant newDeadlineAt;
        if (tieBreak.getPausedAt() != null && tieBreak.getDeadlineAt() != null) {
            // Keep the original shared deadline and shift it by actual paused time.
            // remainingSecondsAtPause is an integer API snapshot; it need not lose sub-second timer accuracy.
            java.time.Duration pausedDuration = java.time.Duration.between(tieBreak.getPausedAt(), resumedAt);
            if (pausedDuration.isNegative()) pausedDuration = java.time.Duration.ZERO;
            newDeadlineAt = tieBreak.getDeadlineAt().plus(pausedDuration);
        } else {
            newDeadlineAt = resumedAt.plusSeconds(remainingSeconds);
        }

        tieBreak.setStatus(TieBreakStatus.ACTIVE);
        tieBreak.setPausedAt(null);
        tieBreak.setRemainingSecondsAtPause(null);
        tieBreak.setPauseCause(PauseCause.NONE);
        tieBreak.setDeadlineAt(newDeadlineAt);
        tieBreak.setUpdatedAt(resumedAt);
        TieBreak saved = tieBreakRepository.save(tieBreak);
        for (TieBreakQuestion slot : tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId())) {
            slot.setDeadlineAt(newDeadlineAt);
            tieBreakQuestionRepository.save(slot);
        }

        auditLogService.recordAdminEvent(
                actingAdmin,
                AUDIT_SUPER_OVER_RESUMED,
                AUDIT_ENTITY_TYPE,
                saved.getId(),
                Map.of(
                        "competition_id", saved.getCompetition().getId().toString(),
                        "resumed_at", resumedAt.toString(),
                        "remaining_seconds", remainingSeconds,
                        "new_deadline_at", newDeadlineAt.toString()
                ));
        return saved;
    }

    /**
     * Classify a legacy PAUSED Super Over whose {@code pause_cause} is NULL.
     *
     * <p>Option 4 recovery: an existing pre-V26 pause is never resumed automatically
     * while its cause is unknown. An authorized ACTIVE Admin chooses whether that
     * pause was independent or competition-wide; the selection is persisted and
     * audited. An INDEPENDENT selection leaves the Super Over PAUSED for the normal
     * independent resume action. A GLOBAL selection keeps it PAUSED while the
     * competition is still globally paused; if the competition was already globally
     * resumed, the Super Over is resumed atomically in the same transaction using the
     * preserved shared timer, with a separate {@code SUPER_OVER_RESUMED} audit entry.
     *
     * <p>Only a PAUSED Super Over with a NULL cause may be recovered; already
     * classified pauses, non-paused states, and duplicate recovery are rejected.
     * No resolution note is required. No competition or normal-round state is changed.
     */
    @Transactional
    public TieBreak recoverLegacyPauseCause(UUID tieBreakId, AdminUser actingAdmin, PauseCause selectedPauseCause) {
        requireActiveAdmin(actingAdmin);
        if (selectedPauseCause != PauseCause.INDEPENDENT && selectedPauseCause != PauseCause.GLOBAL) {
            throw new InvalidRequestException("selectedPauseCause must be INDEPENDENT or GLOBAL");
        }

        tieBreakRepository.acquireTieBreakWriteLock();
        TieBreak tieBreak = requireTieBreakForUpdate(tieBreakId);

        if (tieBreak.getStatus() != TieBreakStatus.PAUSED) {
            throw new InvalidStateTransitionException(
                    "Legacy pause cause can only be recovered while the Super Over is PAUSED; current status: "
                            + tieBreak.getStatus());
        }
        if (tieBreak.getPauseCause() != null) {
            throw new InvalidStateTransitionException(
                    "Super Over already has a recorded pause cause: " + tieBreak.getPauseCause());
        }

        Instant recoveredAt = now();
        tieBreak.setPauseCause(selectedPauseCause);
        tieBreak.setUpdatedAt(recoveredAt);
        TieBreak saved = tieBreakRepository.save(tieBreak);

        auditLogService.recordAdminEvent(
                actingAdmin,
                AUDIT_SUPER_OVER_PAUSE_CAUSE_RECOVERED,
                AUDIT_ENTITY_TYPE,
                saved.getId(),
                Map.of(
                        "competition_id", saved.getCompetition().getId().toString(),
                        "previous_pause_cause", "NULL",
                        "selected_pause_cause", selectedPauseCause.name(),
                        "recovered_at", recoveredAt.toString()
                ));

        Competition competition = saved.getCompetition();
        boolean globallyPaused = competition != null && Boolean.TRUE.equals(competition.getGlobalPaused());
        if (selectedPauseCause == PauseCause.GLOBAL && !globallyPaused) {
            // The competition pause was already lifted while this legacy row still had a
            // NULL cause, so the existing global-resume path could not find it. Resume it
            // now with the same timer restoration and audit rules as a normal resume.
            saved = resumePausedTieBreakLocked(saved, actingAdmin, recoveredAt);
        }
        return saved;
    }

    // =====================================================================
    // Winner evaluation (highest correct count; earliest correct on tie; serialized)
    // =====================================================================

    /**
     * Evaluate the currently active Super Over question <b>after its shared deadline</b>
     * and settle. Serialized: {@code PESSIMISTIC_WRITE} on tie break + slot + advisory
     * lock; authoritative server timestamps at stored microsecond precision. No-op if
     * there is no active expired slot or it is already settled. Read-only w.r.t. main
     * scoring (never touches round_scores/score_events).
     */
    @Transactional
    public TieBreak evaluateActiveSlot(UUID tieBreakId) {
        // Advisory first, then row lock (consistent ordering avoids deadlock).
        tieBreakRepository.acquireTieBreakWriteLock();
        TieBreak tieBreak = requireTieBreakForUpdate(tieBreakId);
        settleCurrentSlotIfExpiredLocked(tieBreak, now());
        return tieBreak;
    }

    /** Freeze an active Super Over as part of the existing competition-wide pause. */
    @Transactional
    public void pauseForGlobalCompetition(UUID competitionId, Instant pausedAt) {
        tieBreakRepository.acquireTieBreakWriteLock();
        tieBreakRepository.findByCompetitionIdAndStatus(competitionId, TieBreakStatus.ACTIVE).ifPresent(tieBreak -> {
            Instant at = pausedAt == null ? now() : pausedAt;
            long remaining = tieBreak.getDeadlineAt() == null ? 0
                    : Math.max(0, java.time.Duration.between(at, tieBreak.getDeadlineAt()).getSeconds());
            tieBreak.setStatus(TieBreakStatus.PAUSED);
            tieBreak.setPausedAt(at);
            tieBreak.setRemainingSecondsAtPause((int) Math.min(Integer.MAX_VALUE, remaining));
            tieBreak.setPauseCause(PauseCause.GLOBAL);
            tieBreak.setUpdatedAt(at);
            tieBreakRepository.save(tieBreak);
        });
    }

    /** Resume the frozen timer only when the competition-wide pause is lifted. */
    @Transactional
    public void resumeForGlobalCompetition(UUID competitionId, Instant resumedAt) {
        tieBreakRepository.acquireTieBreakWriteLock();
        tieBreakRepository.findByCompetitionIdAndPauseCause(competitionId, PauseCause.GLOBAL).ifPresent(tieBreak -> {
            Instant at = resumedAt == null ? now() : resumedAt;
            int remaining = tieBreak.getRemainingSecondsAtPause() == null
                    ? 0 : Math.max(0, tieBreak.getRemainingSecondsAtPause());
            Instant deadline = at.plusSeconds(remaining);
            tieBreak.setStatus(TieBreakStatus.ACTIVE);
            tieBreak.setPausedAt(null);
            tieBreak.setRemainingSecondsAtPause(null);
            tieBreak.setPauseCause(PauseCause.NONE);
            tieBreak.setDeadlineAt(deadline);
            tieBreak.setUpdatedAt(at);
            tieBreakRepository.save(tieBreak);
            for (TieBreakQuestion slot : tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId())) {
                slot.setDeadlineAt(deadline);
                tieBreakQuestionRepository.save(slot);
            }
        });
    }

    /**
     * Scheduled settling of expired active slots (mirrors round auto-close). Does not
     * start the next question; no sixth question is ever created; no winner is invented.
     */
    @Scheduled(fixedDelay = 30_000)
    @Transactional
    public void settleExpiredSuperOverSlots() {
        // Single transaction; serialized per tie break + global advisory; private helper
        // avoids self-invocation proxy issues. No sixth question; no invented winner.
        tieBreakRepository.acquireTieBreakWriteLock();
        Instant now = now();
        for (TieBreak tieBreak : tieBreakRepository.findAll()) {
            if (tieBreak.getStatus() != TieBreakStatus.ACTIVE) {
                continue;
            }
            if (tieBreak.getCompetition() != null && Boolean.TRUE.equals(tieBreak.getCompetition().getGlobalPaused())) {
                continue;
            }
            settleCurrentSlotIfExpiredLocked(tieBreak, now);
        }
    }

    /** Settle the current slot if it is active, started, unsettled, and its shared deadline has passed. */
    private void settleCurrentSlotIfExpiredLocked(TieBreak tieBreak, Instant now) {
        if (tieBreak.getStatus() != TieBreakStatus.ACTIVE) {
            return;
        }
        Instant deadline = tieBreak.getDeadlineAt();
        if (tieBreak.getStartedAt() == null || deadline == null || deadline.isAfter(now)) {
            return; // not started, or already settled
        }
        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        if (slots.isEmpty() || slots.stream().allMatch(slot -> slot.getClosedAt() != null)) return;
        List<TieBreakQuestion> lockedSlots = slots.stream()
                .map(slot -> tieBreakQuestionRepository.findByIdForUpdate(slot.getId()).orElse(slot))
                .toList();
        if (lockedSlots.stream().allMatch(slot -> slot.getClosedAt() != null)) return;
        if (entityManager != null) {
            entityManager.flush();
        }

        List<Submission> submissions = new ArrayList<>();
        for (TieBreakQuestion slot : lockedSlots) {
            submissions.addAll(submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot.getId()));
            slot.setClosedAt(now);
            tieBreakQuestionRepository.save(slot);
        }
        UUID winnerTeamId = resolveScoreWinner(
                submissions,
                tieBreakParticipantRepository.findByTieBreakId(tieBreak.getId()).stream()
                        .map(participant -> participant.getTeam().getId()).toList(),
                deadline);

        if (winnerTeamId != null) {
            Team winner = teamRepository.findById(winnerTeamId).orElse(null);
            tieBreak.setStatus(TieBreakStatus.COMPLETED);
            tieBreak.setWinnerTeam(winner);
            tieBreak.setClosedAt(now);
            tieBreak.setUpdatedAt(now);
            tieBreakRepository.save(tieBreak);
            auditLogService.recordSystemEvent(
                    AUDIT_SUPER_OVER_COMPLETED, AUDIT_ENTITY_TYPE, tieBreak.getId(),
                    Map.of(
                            "winner_team_id", winnerTeamId.toString(),
                            "question_count", lockedSlots.size(),
                            "deadline_at", deadline.toString()
                    )
            );
            return;
        }

        tieBreak.setStatus(TieBreakStatus.UNRESOLVED);
        tieBreak.setClosedAt(now);
        tieBreak.setUpdatedAt(now);
        tieBreakRepository.save(tieBreak);
        auditLogService.recordSystemEvent(
                AUDIT_SUPER_OVER_UNRESOLVED, AUDIT_ENTITY_TYPE, tieBreak.getId(),
                Map.of("question_count", lockedSlots.size(),
                        "reason", "no correct submission or highest correct-answer count remains tied with an exactly tied acceptedAt"));
    }

    /**
     * @return the team with the most correctly answered published Super Over questions;
     *         when counts are equal, the unique team with the earliest server-authoritative
     *         {@code acceptedAt} of a correct submission. Only incorrect and post-deadline
     *         submissions are excluded; attempting every published question is not required.
     *         Returns {@code null} when no correct submission exists or the deciding
     *         timestamps are exactly tied, for existing UNRESOLVED Admin resolution.
     */
    private static UUID resolveScoreWinner(List<Submission> submissions, List<UUID> participantIds, Instant deadline) {
        Map<UUID, Integer> correctAnswers = new HashMap<>();
        Map<UUID, Instant> earliestCorrectAcceptedAt = new HashMap<>();
        for (UUID participantId : participantIds) correctAnswers.put(participantId, 0);
        Set<UUID> participantIdSet = new HashSet<>(correctAnswers.keySet());
        for (Submission submission : submissions) {
            if (!isEligibleSuperOverSubmission(submission, participantIdSet, deadline)) continue;
            UUID teamId = submission.getTeam().getId();
            Instant acceptedAt = submission.getSubmittedAt(); // server-authoritative acceptedAt
            correctAnswers.merge(teamId, 1, Integer::sum);
            earliestCorrectAcceptedAt.merge(teamId, acceptedAt,
                    (left, right) -> left.isBefore(right) ? left : right);
        }
        int highestCorrectAnswers = correctAnswers.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        if (highestCorrectAnswers == 0) return null;
        List<UUID> highestTeams = correctAnswers.entrySet().stream()
                .filter(entry -> entry.getValue() == highestCorrectAnswers)
                .map(Map.Entry::getKey)
                .toList();
        if (highestTeams.size() == 1) return highestTeams.get(0);
        Instant earliest = highestTeams.stream().map(earliestCorrectAcceptedAt::get)
                .filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        if (earliest == null) return null;
        List<UUID> earliestTeams = highestTeams.stream()
                .filter(teamId -> earliest.equals(earliestCorrectAcceptedAt.get(teamId))).toList();
        return earliestTeams.size() == 1 ? earliestTeams.get(0) : null;
    }

    /**
     * Single eligibility rule shared by automatic winner determination and standings.
     * A submission counts only when it belongs to a registered participant, has a
     * non-null server-authoritative acceptedAt (submittedAt), was accepted before the
     * shared deadline, and is correct. A missing deadline is treated defensively as
     * ineligible rather than inventing a fallback deadline.
     */
    private static boolean isEligibleSuperOverSubmission(Submission submission, Set<UUID> participantIds, Instant deadline) {
        if (submission == null || submission.getTeam() == null || submission.getTeam().getId() == null) return false;
        Instant acceptedAt = submission.getSubmittedAt();
        return acceptedAt != null
                && deadline != null
                && acceptedAt.isBefore(deadline)
                && Boolean.TRUE.equals(submission.getIsCorrect())
                && participantIds.contains(submission.getTeam().getId());
    }

    // =====================================================================
    // Super Over submission (DDD §6.4; API §14.3)
    // =====================================================================

    /**
     * Accept a participating team's answer to the currently active Super Over slot.
     * Append-only; one accepted answer per team per question; 0 points; no score events;
     * no main-scoring changes. Server time authoritative; shared deadline enforced;
     * same-option retry returns the already-accepted submission; a different selected
     * option for an already-accepted question conflicts; serialized with locks;
     * participant eligibility + slot relationship + option ownership validated.
     * Global pause enforcement: submissions are rejected when the competition is globally paused.
     */
    @Transactional
    public SubmissionResult acceptSuperOverAnswer(UUID teamId, UUID tieBreakQuestionId, UUID selectedOptionId) {
        if (teamId == null) {
            throw new InvalidRequestException("teamId must not be null");
        }
        if (tieBreakQuestionId == null) {
            throw new InvalidRequestException("tieBreakQuestionId must not be null");
        }
        if (selectedOptionId == null) {
            throw new InvalidRequestException("selectedOptionId must not be null");
        }

        // Account state is checked before revealing whether any Super Over data exists.
        Team team = requireActiveTeam(teamId);

        tieBreakRepository.acquireTieBreakWriteLock();
        TieBreakQuestion slotPeek = tieBreakQuestionRepository.findById(tieBreakQuestionId)
                .orElseThrow(() -> new ResourceNotFoundException("Super Over question not found: " + tieBreakQuestionId));
        TieBreak tieBreak = requireTieBreakForUpdate(slotPeek.getTieBreak().getId());

        Competition competition = tieBreak.getCompetition();

        // Once the competition has ended (COMPLETED / ARCHIVED / CANCELLED), no
        // team participation or answer submissions are accepted.
        if (competition != null && competition.getStatus() != null
                && (competition.getStatus() == CompetitionStatus.COMPLETED
                || competition.getStatus() == CompetitionStatus.ARCHIVED
                || competition.getStatus() == CompetitionStatus.CANCELLED)) {
            throw new InvalidStateTransitionException("The competition has ended; no further submissions are accepted");
        }

        // Serialize everything on a global advisory lock FIRST, then take row locks in a
        // consistent order (tie break, then slot) to avoid deadlock with winner evaluation.
        TieBreakQuestion slot = tieBreakQuestionRepository.findByIdForUpdate(tieBreakQuestionId)
                .orElseThrow(() -> new ResourceNotFoundException("Super Over question not found: " + tieBreakQuestionId));

        // Only registered Super Over participants may submit.
        if (!tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreak.getId(), teamId)) {
            throw new ForbiddenOperationException("Team is not a registered Super Over participant");
        }

        Question question = slot.getQuestion();
        if (question == null || question.getQuestionScope() != QuestionScope.SUPER_OVER) {
            throw new InvalidStateTransitionException("Super Over slot does not reference a SUPER_OVER question");
        }

        // Retry / duplicate: one accepted submission per team per question per
        // competition; append-only; never double-counted. Same-option retry
        // returns the original accepted submission; a different selected
        // option for an already-accepted question conflicts. Answers in other
        // competitions are fully isolated.
        UUID competitionId = competition == null ? null : competition.getId();
        Optional<Submission> existing = competitionId == null
                ? Optional.empty()
                : submissionRepository.findByCompetitionIdAndTeamIdAndQuestionId(competitionId, teamId, question.getId());
        if (existing.isPresent()) {
            return acceptedRetry(existing.get(), question.getId(), selectedOptionId);
        }

        if (competition != null && Boolean.TRUE.equals(competition.getGlobalPaused())) {
            throw new InvalidStateTransitionException("Submissions are rejected due to global pause");
        }

        // Any selected question may be answered until the one shared overall deadline.
        if (tieBreak.getStatus() != TieBreakStatus.ACTIVE) {
            throw new InvalidStateTransitionException("Super Over is not active; current status: " + tieBreak.getStatus());
        }
        if (slot.getStartedAt() == null) {
            throw new InvalidStateTransitionException("Question slot is not active yet");
        }
        if (slot.getClosedAt() != null) {
            throw new InvalidStateTransitionException("Question slot is already closed");
        }
        Instant now = now();
        Instant deadline = tieBreak.getDeadlineAt();
        if (deadline == null || !now.isBefore(deadline)) {
            throw new InvalidStateTransitionException("Super Over submission deadline has passed");
        }

        // The selected option must belong to the slot's question.
        QuestionOption selectedOption = questionOptionRepository.findById(selectedOptionId)
                .orElseThrow(() -> new ResourceNotFoundException("Selected option not found: " + selectedOptionId));
        if (selectedOption.getQuestion() == null || !question.getId().equals(selectedOption.getQuestion().getId())) {
            throw new InvalidStateTransitionException("Selected option does not belong to this question");
        }

        // Correctness is server-determined; the 100-point award is SO-only.
        boolean isCorrect = Boolean.TRUE.equals(selectedOption.getIsCorrect());
        Instant submittedAt = now; // already truncated to microsecond precision by now()

        Submission submission = new Submission(
                team,
                question,
                selectedOption,
                null /* round_id NULL for Super Over */,
                slot,
                submittedAt,
                isCorrect,
                isCorrect ? SUPER_OVER_POINTS_AWARDED : 0,
                submittedAt,
                competitionId
        );
        Submission saved = submissionRepository.save(submission);
        if (entityManager != null) {
            entityManager.flush();
        }

        // Append-only submission only. NO score_events; NO round_scores; main score &
        // leaderboard untouched. Winner is evaluated after close, serialized.
        return new SubmissionResult(saved.getId(), question.getId(), saved.getSubmittedAt(), false /* alreadyAccepted */);
    }

    // =====================================================================
    // Resolution of UNRESOLVED Super Over (DDD §11.9; API §14.4)
    // An Admin may resolve an UNRESOLVED Super Over by selecting the winner from
    // eligible participating teams. Requires a mandatory resolution note. Persists
    // admin identity, timestamp and append-only audit event. Rejects unauthorized
    // teams, invalid states and duplicate resolutions. Never selects a winner
    // automatically.
    // =====================================================================

    /**
     * Resolve an UNRESOLVED Super Over by selecting the winner from eligible
     * participating teams. Authorized ACTIVE admin required. The winning team must
     * be a registered participant of the tie break. After resolution the status
     * becomes COMPLETED with the winner team recorded; an append-only audit event
     * is written with the resolution note and admin identity.
     *
     * @param tieBreakId         the Super Over tie break to resolve
     * @param actingAdmin        the authorized active admin
     * @param resolutionNote     mandatory note describing the resolution decision
     * @param winnerTeamId       the winning team ID (must be an eligible participant)
     * @return the resolved TieBreak
     * @throws InvalidStateTransitionException if the tie break is not UNRESOLVED,
     *         the winner is not an eligible participant, or the tie break is already resolved
     * @throws ForbiddenOperationException     if the admin is not active
     */
    @Transactional
    public TieBreak resolveSuperOver(UUID tieBreakId, AdminUser actingAdmin, String resolutionNote, UUID winnerTeamId) {
        requireActiveAdmin(actingAdmin);

        // The resolution note is mandatory: an organizer-approved decision must be recorded explicitly.
        if (resolutionNote == null || resolutionNote.isBlank()) {
            throw new InvalidRequestException("resolutionNote is required");
        }

        TieBreak tieBreak = requireTieBreakForUpdate(tieBreakId);

        // Only UNRESOLVED ties may be resolved; COMPLETED or already-resolved ties are rejected
        if (tieBreak.getStatus() != TieBreakStatus.UNRESOLVED) {
            throw new InvalidStateTransitionException(
                    "Super Over can only be resolved when its status is UNRESOLVED; current status: " + tieBreak.getStatus());
        }

        // The winner must be a registered participant of this tie break
        if (!tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreak.getId(), winnerTeamId)) {
            throw new ForbiddenOperationException("Selected winner team is not a registered Super Over participant");
        }

        Team winner = teamRepository.findById(winnerTeamId).orElseThrow(
                () -> new ResourceNotFoundException("Winner team not found: " + winnerTeamId));

        // Record the resolution: set winner, status, and append-only audit
        tieBreak.setWinnerTeam(winner);
        tieBreak.setStatus(TieBreakStatus.COMPLETED);
        tieBreak.setResolutionNote(resolutionNote);
        tieBreak.setClosedAt(now());
        tieBreak.setUpdatedAt(now());
        TieBreak saved = tieBreakRepository.save(tieBreak);

        auditLogService.recordAdminEvent(
                actingAdmin,
                AUDIT_SUPER_OVER_RESOLVED,
                AUDIT_ENTITY_TYPE,
                saved.getId(),
                Map.of(
                        "competition_id", saved.getCompetition().getId().toString(),
                        "resolution_note", resolutionNote,
                        "winner_team_id", winnerTeamId.toString(),
                        "resolved_at", now().toString()
                )
        );
        return saved;
    }

    // =====================================================================
    // Read projections (no answer keys)
    // =====================================================================

    @Transactional(readOnly = true)
    public Map<UUID, Boolean> getAcceptedAnswersForTeam(UUID teamId) {
        TieBreak tieBreak = findParticipatingTieBreakForTeam(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("No Super Over found for team: " + teamId));
        requireParticipant(tieBreak, teamId);

        Map<UUID, Boolean> accepted = new HashMap<>();
        for (TieBreakQuestion slot : tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId())) {
            Optional<Submission> sub = submissionRepository.findByTieBreakQuestionIdAndTeamId(slot.getId(), teamId);
            accepted.put(slot.getId(), sub.isPresent());
        }
        return accepted;
    }

    @Transactional(readOnly = true)
    public Map<UUID, UUID> getSelectedOptionIdsForTeam(UUID teamId) {
        TieBreak tieBreak = findParticipatingTieBreakForTeam(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("No Super Over found for team: " + teamId));
        requireParticipant(tieBreak, teamId);

        Map<UUID, UUID> selectedOptions = new HashMap<>();
        for (TieBreakQuestion slot : tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId())) {
            Optional<Submission> sub = submissionRepository.findByTieBreakQuestionIdAndTeamId(slot.getId(), teamId);
            if (sub.isPresent() && sub.get().getSelectedOption() != null) {
                selectedOptions.put(slot.getId(), sub.get().getSelectedOption().getId());
            }
        }
        return selectedOptions;
    }

    @Transactional(readOnly = true)
    public SuperOverAdminView getAdminView(UUID tieBreakId) {
        TieBreak tieBreak = requireTieBreak(tieBreakId);
        return toAdminView(tieBreak);
    }

    @Transactional(readOnly = true)
    public SuperOverTeamView getTeamView(UUID teamId, UUID tieBreakId) {
        // Participant-scoped projection; resolve the team's single Super Over.
        requireActiveTeam(teamId);
        TieBreak tieBreak = tieBreakId != null
                ? requireTieBreak(tieBreakId)
                : findParticipatingTieBreakForTeam(teamId)
                        .orElseThrow(() -> new ResourceNotFoundException("No Super Over found for team: " + teamId));
        requireParticipant(tieBreak, teamId);
        return toTeamView(tieBreak, teamId);
    }

    @Transactional(readOnly = true)
    public SuperOverTeamView getTeamView(UUID teamId) {
        return getTeamView(teamId, null);
    }

    @Transactional(readOnly = true)
    public Optional<TieBreakQuestion> getCurrentSlot(UUID tieBreakId) {
        TieBreak tieBreak = requireTieBreak(tieBreakId);
        short number = tieBreak.getCurrentQuestionNumber();
        if (number < 1 || number > SUPER_OVER_QUESTION_COUNT) {
            return Optional.empty();
        }
        return tieBreakQuestionRepository.findByTieBreakIdAndQuestionNumber(tieBreakId, number);
    }

    @Transactional(readOnly = true)
    public List<TeamQuestionView> getCurrentQuestionForTeam(UUID teamId) {
        requireActiveTeam(teamId);
        TieBreak tieBreak = findParticipatingTieBreakForTeam(teamId)
                .orElseThrow(() -> new ResourceNotFoundException("No Super Over found for team: " + teamId));
        requireParticipant(tieBreak, teamId);
        if (tieBreak.getStatus() != TieBreakStatus.ACTIVE && tieBreak.getStatus() != TieBreakStatus.PAUSED) {
            throw new InvalidStateTransitionException("Super Over questions are unavailable; status: " + tieBreak.getStatus());
        }
        List<TieBreakQuestion> slots = tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId());
        if (slots.isEmpty() || slots.stream().anyMatch(slot -> slot.getStartedAt() == null || slot.getClosedAt() != null)) {
            throw new InvalidStateTransitionException("Selected Super Over questions are not active");
        }
        return slots.stream().map(slot -> {
            Question q = slot.getQuestion();
            return new TeamQuestionView(
                    q.getId(), q.getQuestionScope(), q.getQuestionText(), q.getContentFormat(),
                    q.getMediaUrl(), q.getMediaAltText(), q.getDifficulty(), q.getPoints(),
                    questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(q.getId()).stream()
                            .map(opt -> new TeamQuestionView.TeamQuestionOptionView(
                                    opt.getId(), opt.getOptionLabel(), opt.getOptionText(), opt.getContentFormat(),
                                    opt.getMediaUrl(), opt.getMediaAltText()))
                            .toList());
        }).toList();
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    private static SubmissionResult acceptedRetry(Submission existing, UUID questionId, UUID selectedOptionId) {
        UUID existingOptionId = existing.getSelectedOption() == null ? null : existing.getSelectedOption().getId();
        if (existingOptionId == null || !selectedOptionId.equals(existingOptionId)) {
            throw new ConflictException("A different answer has already been accepted for this question");
        }

        UUID existingQuestionId = existing.getQuestion() == null ? questionId : existing.getQuestion().getId();
        return new SubmissionResult(
                existing.getId(),
                existingQuestionId == null ? questionId : existingQuestionId,
                existing.getSubmittedAt(),
                true /* alreadyAccepted */
        );
    }

    /**
     * Round {@value #SUPER_OVER_AFTER_ROUND} of the competition must exist and its results
     * must be verified or published ({@code RESULTS_VERIFIED} / {@code RESULTS_PUBLISHED}).
     */
    private Round requireVerifiedRound4(UUID competitionId) {
        Round round4 = roundRepository.findByCompetitionIdAndRoundNumber(competitionId, (short) SUPER_OVER_AFTER_ROUND)
                .orElseThrow(() -> new InvalidStateTransitionException(
                        "Super Over requires Round " + SUPER_OVER_AFTER_ROUND + " to exist"));
        RoundStatus r4 = round4.getStatus();
        if (r4 != RoundStatus.RESULTS_VERIFIED && r4 != RoundStatus.RESULTS_PUBLISHED) {
            throw new InvalidStateTransitionException(
                    "Super Over requires Round 4 results to be verified; current status: " + r4);
        }
        return round4;
    }

    private Competition resolveCompetition(UUID competitionId) {
        if (competitionId != null) {
            return competitionRepository.findById(competitionId)
                    .orElseThrow(() -> new ResourceNotFoundException("Competition not found: " + competitionId));
        }
        // No body / no competitionId: use the single competition when unambiguous.
        List<Competition> all = competitionRepository.findAll();
        if (all.size() == 1) {
            return all.get(0);
        }
        throw new InvalidRequestException(
                "competitionId is required when more than one competition exists");
    }

    /**
     * Verified winning-position tie: active teams participating in Round 4 whose cumulative
     * main-competition points equal the maximum. Cumulative = SUM(round_scores.total_points)
     * across rounds 1..4 of the same competition; missing rows = 0; Super Over excluded
     * (Super Over never writes round_scores); read-only.
     */
    private WinningTie findVerifiedWinningPositionTie(UUID competitionId, UUID round4Id) {
        List<Round> rounds = roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId);
        List<Round> scoredRounds = rounds.stream()
                .filter(r -> r.getRoundNumber() != null && r.getRoundNumber() >= 1 && r.getRoundNumber() <= SUPER_OVER_AFTER_ROUND)
                .toList();

        // Candidate participating active teams in Round 4.
        Map<UUID, Team> candidates = new LinkedHashMap<>();
        for (com.mathverse.round.RoundParticipation rp : roundParticipationRepository
                .findByRoundIdAndEligibilityStatus(round4Id, EligibilityStatus.ELIGIBLE)) {
            if (rp.getTeam() != null && rp.getTeam().getStatus() == TeamStatus.ACTIVE) {
                candidates.putIfAbsent(rp.getTeam().getId(), rp.getTeam());
            }
        }

        // Cumulative main-competition points across rounds 1..4 of this competition; missing = 0.
        Map<UUID, Integer> cumulative = new HashMap<>();
        for (Round round : scoredRounds) {
            for (RoundScore score : roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round.getId())) {
                if (score.getTeam() == null || score.getTeam().getId() == null) {
                    continue;
                }
                cumulative.merge(score.getTeam().getId(), intValue(score.getTotalPoints()), Integer::sum);
            }
        }

        int max = 0;
        boolean any = false;
        for (UUID teamId : candidates.keySet()) {
            int points = cumulative.getOrDefault(teamId, 0);
            if (!any || points > max) {
                max = points;
                any = true;
            }
        }
        List<Team> maxScoreTied = new ArrayList<>();
        for (Team team : candidates.values()) {
            if (cumulative.getOrDefault(team.getId(), 0) == max) {
                maxScoreTied.add(team);
            }
        }
        Map<UUID, Integer> r4CorrectAnswers = new HashMap<>();
        for (RoundScore score : roundScoreRepository.findByRoundIdOrderByTotalPointsDesc(round4Id)) {
            if (score.getTeam() != null && score.getTeam().getId() != null) {
                r4CorrectAnswers.put(score.getTeam().getId(), intValue(score.getCorrectAnswers()));
            }
        }
        int maxCorrect = maxScoreTied.stream()
                .mapToInt(team -> r4CorrectAnswers.getOrDefault(team.getId(), 0))
                .max().orElse(0);
        List<Team> tied = new ArrayList<>(maxScoreTied.stream()
                .filter(team -> r4CorrectAnswers.getOrDefault(team.getId(), 0) == maxCorrect)
                .toList());
        // Stable ordering is for deterministic persistence only, never an automatic enrollment.
        tied.sort(Comparator.comparing(Team::getId));

        // All Round 4 eligible participants with their scores, for ineligible-team reporting.
        List<TeamScore> allCandidates = new ArrayList<>();
        for (Team team : candidates.values()) {
            UUID teamId = team.getId();
            allCandidates.add(new TeamScore(
                    teamId,
                    team.getTeamName(),
                    cumulative.getOrDefault(teamId, 0),
                    r4CorrectAnswers.getOrDefault(teamId, 0)
            ));
        }

        return new WinningTie(tied, max, maxCorrect, allCandidates);
    }

    /** Result of winning-position tie detection. */
    private record WinningTie(
            List<Team> tiedTeams,
            int maxCumulativePoints,
            int round4CorrectAnswers,
            List<TeamScore> allCandidates
    ) {
    }

    /** A Round 4 eligible participant with its cumulative and Round 4 scores. */
    private record TeamScore(UUID teamId, String teamName, int cumulativeScore, int round4CorrectAnswers) {
    }

    private static List<Question> orderPreparedQuestions(List<Question> prepared) {
        List<Question> copy = new ArrayList<>(prepared);
        copy.sort(Comparator
                .comparing(Question::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Question::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        return copy;
    }

    private void validatePreparedSuperOverQuestions(List<Question> ordered) {
        if (ordered.isEmpty() || ordered.size() > 2) {
            throw new InvalidStateTransitionException(
                    "Super Over requires one or two selected HARD questions");
        }
        java.util.Set<UUID> ids = new java.util.HashSet<>();
        for (Question q : ordered) {
            if (q.getQuestionScope() != QuestionScope.SUPER_OVER) {
                throw new InvalidStateTransitionException("Super Over question must have scope SUPER_OVER");
            }
            if (q.getDifficulty() != QuestionDifficulty.HARD) {
                throw new InvalidStateTransitionException("Super Over questions must be HARD");
            }
            if (!Integer.valueOf(0).equals(q.getPoints())) {
                throw new InvalidStateTransitionException("Prepared Super Over question-bank points must be 0");
            }
            if (q.getRound() != null) {
                throw new InvalidStateTransitionException("Super Over questions must not reference a main round");
            }
            if (!ids.add(q.getId())) {
                throw new InvalidStateTransitionException("Super Over questions must not repeat");
            }
            List<QuestionOption> options = questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(q.getId());
            if (options.size() != 4 || options.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count() != 1) {
                throw new InvalidStateTransitionException(
                        "Super Over question must have 4 options and exactly 1 correct option");
            }
        }
    }

    private TieBreakQuestion findCurrentSlot(TieBreak tieBreak) {
        return findCurrentSlot(tieBreak, tieBreak.getCurrentQuestionNumber());
    }

    private TieBreakQuestion findCurrentSlot(TieBreak tieBreak, short number) {
        return tieBreakQuestionRepository.findByTieBreakIdAndQuestionNumber(tieBreak.getId(), number)
                .orElseThrow(() -> new InvalidStateTransitionException(
                        "No prepared question slot " + number + " for Super Over " + tieBreak.getId()));
    }

    private Optional<TieBreak> findParticipatingTieBreakForTeam(UUID teamId) {
        for (TieBreakParticipant p : tieBreakParticipantRepository.findAll()) {
            if (p.getTeam() != null && teamId.equals(p.getTeam().getId())) {
                return Optional.ofNullable(p.getTieBreak());
            }
        }
        return Optional.empty();
    }

    private void requireParticipant(TieBreak tieBreak, UUID teamId) {
        if (!tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(tieBreak.getId(), teamId)) {
            throw new ForbiddenOperationException("Team is not a registered Super Over participant");
        }
    }

    private Team requireActiveTeam(UUID teamId) {
        if (teamId == null) {
            throw new InvalidRequestException("teamId must not be null");
        }
        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new ForbiddenOperationException("Only active teams may access Super Over"));
        if (team.getStatus() != TeamStatus.ACTIVE) {
            throw new ForbiddenOperationException("Only active teams may access Super Over");
        }
        return team;
    }

    private TieBreak requireTieBreak(UUID tieBreakId) {
        if (tieBreakId == null) {
            throw new InvalidRequestException("tieBreakId must not be null");
        }
        return tieBreakRepository.findById(tieBreakId)
                .orElseThrow(() -> new ResourceNotFoundException("Super Over not found: " + tieBreakId));
    }

    private TieBreak requireTieBreakForUpdate(UUID tieBreakId) {
        if (tieBreakId == null) {
            throw new InvalidRequestException("tieBreakId must not be null");
        }
        return tieBreakRepository.findByIdForUpdate(tieBreakId)
                .orElseThrow(() -> new ResourceNotFoundException("Super Over not found: " + tieBreakId));
    }

    private SuperOverAdminView toAdminView(TieBreak t) {
        return new SuperOverAdminView(
                t.getId(),
                t.getCompetition() == null ? null : t.getCompetition().getId(),
                t.getStatus(),
                t.getPauseCause(),
                t.getCurrentQuestionNumber(),
                t.getStartedAt(),
                t.getDeadlineAt(),
                t.getRemainingSecondsAtPause(),
                t.getClosedAt(),
                t.getWinnerTeam() == null ? null : t.getWinnerTeam().getId(),
                t.getResolutionNote(),
                tieBreakParticipantRepository.findByTieBreakId(t.getId()).stream()
                        .map(p -> new SuperOverParticipantView(p.getTeam().getId(), p.getTeam().getTeamName()))
                        .toList(),
                tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(t.getId()).stream()
                        .map(this::toSlotView)
                        .toList()
        );
    }

    private SuperOverTeamView toTeamView(TieBreak t, UUID teamId) {
        return new SuperOverTeamView(
                t.getId(),
                t.getCompetition() == null ? null : t.getCompetition().getId(),
                t.getStatus(),
                t.getCurrentQuestionNumber(),
                t.getDeadlineAt(),
                t.getRemainingSecondsAtPause(),
                t.getWinnerTeam() == null ? null : t.getWinnerTeam().getId(),
                tieBreakParticipantRepository.existsByTieBreakIdAndTeamId(t.getId(), teamId),
                tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(t.getId()).stream()
                        .map(this::toSlotView)
                        .toList(),
                toStandings(t)
        );
    }

    private List<SuperOverStandingView> toStandings(TieBreak tieBreak) {
        if (tieBreak.getStatus() != TieBreakStatus.COMPLETED && tieBreak.getStatus() != TieBreakStatus.UNRESOLVED) {
            return List.of();
        }
        UUID winnerId = tieBreak.getWinnerTeam() == null ? null : tieBreak.getWinnerTeam().getId();
        Instant deadline = tieBreak.getDeadlineAt();

        Map<UUID, Integer> scores = new HashMap<>();
        Map<UUID, Integer> correctAnswers = new HashMap<>();
        Map<UUID, Instant> earliestCorrect = new HashMap<>();
        Map<UUID, Team> teams = new HashMap<>();
        for (TieBreakParticipant participant : tieBreakParticipantRepository.findByTieBreakId(tieBreak.getId())) {
            UUID id = participant.getTeam().getId();
            teams.put(id, participant.getTeam());
            scores.put(id, 0);
            correctAnswers.put(id, 0);
        }
        Set<UUID> participantIds = teams.keySet();
        for (TieBreakQuestion slot : tieBreakQuestionRepository.findByTieBreakIdOrderByQuestionNumberAsc(tieBreak.getId())) {
            for (Submission submission : submissionRepository.findByTieBreakQuestionIdOrderBySubmittedAtAsc(slot.getId())) {
                if (!isEligibleSuperOverSubmission(submission, participantIds, deadline)) continue;
                UUID id = submission.getTeam().getId();
                scores.merge(id, intValue(submission.getPointsAwarded()), Integer::sum);
                correctAnswers.merge(id, 1, Integer::sum);
                earliestCorrect.merge(id, submission.getSubmittedAt(),
                        (left, right) -> left.isBefore(right) ? left : right);
            }
        }

        // Ranking criteria for the remaining (non-winner) teams, aligned with winner rules:
        // 1. Higher correct-answer count; 2. earlier accepted correct submission timestamp;
        // 3. exact tie shares the same placement.
        // Score/pointsAwarded are preserved for display but NEVER override correct-answer
        // ranking, so inconsistent points data cannot change placements.
        // The natural-order tie-breaker only stabilises sort order - it never splits a
        // placement tie, so teams with identical correct-answers/timestamp share a rank.
        Comparator<UUID> rankComparator = Comparator
                .comparing((UUID id) -> correctAnswers.getOrDefault(id, 0), Comparator.reverseOrder())
                .thenComparing(id -> earliestCorrect.get(id), Comparator.nullsLast(Comparator.naturalOrder()));
        Comparator<UUID> sortComparator = rankComparator.thenComparing(Comparator.naturalOrder());

        // The existing Super Over winner is fixed at placement 1 and is excluded from the
        // dynamic ranking of the remaining teams. Winner determination itself is unchanged.
        // Defensive: ignore a winner id that is not a participant row (inconsistent data)
        // rather than inventing a team row or throwing.
        boolean winnerPresent = winnerId != null && teams.containsKey(winnerId);
        // COMPLETED without a valid winner is inconsistent: preserve participant data and
        // ordering, but do not fabricate a confirmed 1st-place placement.
        boolean completedWithoutValidWinner = tieBreak.getStatus() == TieBreakStatus.COMPLETED && !winnerPresent;
        List<UUID> ranked = new ArrayList<>(teams.keySet());
        ranked.removeIf(id -> winnerPresent && id.equals(winnerId));
        ranked.sort(sortComparator);

        Map<UUID, Integer> placements = new HashMap<>();
        int placement = winnerPresent ? 2 : 1;
        for (int i = 0; i < ranked.size(); i++) {
            if (i > 0 && rankComparator.compare(ranked.get(i - 1), ranked.get(i)) < 0) {
                placement++;
            }
            placements.put(ranked.get(i), placement);
        }

        List<UUID> ordered = new ArrayList<>();
        if (winnerPresent) {
            ordered.add(winnerId);
        }
        ordered.addAll(ranked);

        return ordered.stream()
                .map(id -> new SuperOverStandingView(
                        id,
                        teams.get(id).getTeamName(),
                        scores.getOrDefault(id, 0),
                        completedWithoutValidWinner
                                ? null
                                : (winnerPresent && id.equals(winnerId) ? 1 : placements.get(id))))
                .toList();
    }

    private SuperOverQuestionSlotView toSlotView(TieBreakQuestion s) {
        return new SuperOverQuestionSlotView(
                s.getId(),
                s.getQuestionNumber(),
                s.getQuestion() == null ? null : s.getQuestion().getId(),
                s.getDurationSeconds(),
                s.getStartedAt(),
                s.getDeadlineAt(),
                s.getClosedAt()
        );
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static int intValue(Integer value) {
        return value == null ? 0 : value;
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null || actingAdmin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }
}
