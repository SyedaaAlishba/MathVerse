package com.mathverse.competition;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.question.Question;
import com.mathverse.question.QuestionDifficulty;
import com.mathverse.question.QuestionOption;
import com.mathverse.question.QuestionOptionRepository;
import com.mathverse.question.QuestionRepository;
import com.mathverse.question.QuestionScope;
import com.mathverse.question.QuestionStatus;
import com.mathverse.round.EligibilityStatus;
import com.mathverse.round.Round;
import com.mathverse.round.RoundParticipation;
import com.mathverse.round.RoundParticipationRepository;
import com.mathverse.round.RoundQuestion;
import com.mathverse.round.RoundQuestionRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import com.mathverse.scoring.RoundScore;
import com.mathverse.scoring.RoundScoreRepository;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakRepository;
import com.mathverse.superover.TieBreakStatus;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class CompetitionService {

    /** Canonical main-round configuration for a freshly initialized competition. */
    private static final List<RoundTemplate> MAIN_ROUNDS = List.of(
            new RoundTemplate((short) 1, "Mind Maze", 900),
            new RoundTemplate((short) 2, "Algebra Arena", 1500),
            new RoundTemplate((short) 3, "Number Quest", 1500),
            new RoundTemplate((short) 4, "Data Detectives", 900)
    );

    private final CompetitionRepository competitionRepository;
    private final RoundRepository roundRepository;
    private final TieBreakRepository tieBreakRepository;
    private final AuditLogService auditLogService;
    private final Clock clock;
    private final CompetitionTeamRepository competitionTeamRepository;
    private final RoundQuestionRepository roundQuestionRepository;
    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository questionOptionRepository;
    private final TeamRepository teamRepository;
    private final RoundScoreRepository roundScoreRepository;
    private final RoundParticipationRepository roundParticipationRepository;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    public CompetitionService(
            CompetitionRepository competitionRepository,
            RoundRepository roundRepository,
            TieBreakRepository tieBreakRepository,
            AuditLogService auditLogService,
            CompetitionTeamRepository competitionTeamRepository,
            RoundQuestionRepository roundQuestionRepository,
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            TeamRepository teamRepository,
            RoundScoreRepository roundScoreRepository,
            RoundParticipationRepository roundParticipationRepository
    ) {
        this(competitionRepository, roundRepository, tieBreakRepository, auditLogService,
                competitionTeamRepository, roundQuestionRepository, questionRepository, questionOptionRepository,
                teamRepository, roundScoreRepository, roundParticipationRepository, Clock.systemUTC());
    }

    public CompetitionService(
            CompetitionRepository competitionRepository,
            RoundRepository roundRepository,
            TieBreakRepository tieBreakRepository,
            AuditLogService auditLogService,
            CompetitionTeamRepository competitionTeamRepository,
            RoundQuestionRepository roundQuestionRepository,
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            TeamRepository teamRepository,
            RoundScoreRepository roundScoreRepository,
            RoundParticipationRepository roundParticipationRepository,
            Clock clock
    ) {
        this.competitionRepository = Objects.requireNonNull(competitionRepository, "competitionRepository must not be null");
        this.roundRepository = Objects.requireNonNull(roundRepository, "roundRepository must not be null");
        this.tieBreakRepository = Objects.requireNonNull(tieBreakRepository, "tieBreakRepository must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.competitionTeamRepository = Objects.requireNonNull(competitionTeamRepository, "competitionTeamRepository must not be null");
        this.roundQuestionRepository = Objects.requireNonNull(roundQuestionRepository, "roundQuestionRepository must not be null");
        this.questionRepository = Objects.requireNonNull(questionRepository, "questionRepository must not be null");
        this.questionOptionRepository = Objects.requireNonNull(questionOptionRepository, "questionOptionRepository must not be null");
        this.teamRepository = Objects.requireNonNull(teamRepository, "teamRepository must not be null");
        this.roundScoreRepository = Objects.requireNonNull(roundScoreRepository, "roundScoreRepository must not be null");
        this.roundParticipationRepository = Objects.requireNonNull(roundParticipationRepository, "roundParticipationRepository must not be null");
    }



    /** The current competition is the most recently created one. */
    @Transactional(readOnly = true)
    public Competition getCompetition() {
        return competitionRepository.findFirstByOrderByCreatedAtDesc()
                .orElseThrow(() -> new ResourceNotFoundException("No competition configured"));
    }

    @Transactional(readOnly = true)
    public Competition getCompetition(UUID competitionId) {
        if (competitionId == null) {
            throw new InvalidRequestException("competitionId must not be null");
        }
        return competitionRepository.findById(competitionId)
                .orElseThrow(() -> new ResourceNotFoundException("Competition not found: " + competitionId));
    }

    /** All competitions (current + historical + archived), newest first. */
    @Transactional(readOnly = true)
    public List<Competition> listCompetitions() {
        return competitionRepository.findAllByOrderByCreatedAtDesc();
    }

    /** Completed and archived competitions, newest first. */
    @Transactional(readOnly = true)
    public List<Competition> listHistoricalCompetitions() {
        List<Competition> all = competitionRepository.findAllByOrderByCreatedAtDesc();
        List<Competition> historical = new ArrayList<>();
        for (Competition competition : all) {
            CompetitionStatus status = competition.getStatus();
            if (status == CompetitionStatus.COMPLETED
                    || status == CompetitionStatus.ARCHIVED
                    || status == CompetitionStatus.CANCELLED) {
                historical.add(competition);
            }
        }
        return historical;
    }

    /** End (complete) a competition; preserves every associated record. */
    @Transactional
    public Competition endCompetition(UUID competitionId, AdminUser actingAdmin) {
        return updateStatus(competitionId, CompetitionStatus.COMPLETED, actingAdmin);
    }

    /** Archive a completed competition; preserves every associated record. */
    @Transactional
    public Competition archiveCompetition(UUID competitionId, AdminUser actingAdmin) {
        return updateStatus(competitionId, CompetitionStatus.ARCHIVED, actingAdmin);
    }

    /**
     * Cancel a competition. Cancellation is only allowed before the competition
     * starts ({@link CompetitionStatus#NOT_STARTED}) or while it is paused
     * ({@link CompetitionStatus#ACTIVE} with {@code globalPaused = true}). A
     * running competition ({@link CompetitionStatus#ACTIVE}, not paused) cannot
     * be cancelled; it must be ended instead. Completed and archived competitions
     * remain as they are. CANCELLED is terminal: no further transitions are
     * possible and every associated record is preserved.
     */
    @Transactional
    public Competition cancelCompetition(UUID competitionId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (competitionId == null) {
            throw new InvalidRequestException("competitionId must not be null");
        }

        // Serialize with competition end/archive/delete so the state under which
        // cancellation is validated cannot change between the check and the save.
        competitionRepository.acquireCompetitionDeletionLock();

        Competition competition = competitionRepository.findById(competitionId)
                .orElseThrow(() -> new ResourceNotFoundException("Competition not found: " + competitionId));

        CompetitionStatus current = competition.getStatus();
        if (!isCancelEligible(competition)) {
            String detail = current == CompetitionStatus.ACTIVE
                    ? "Cancellation is not allowed while the competition is running; end it instead."
                    : "Competition is already in a terminal state and cannot be cancelled.";
            throw new InvalidStateTransitionException(
                    "A competition can only be cancelled before it starts (NOT_STARTED) or while it is paused; "
                            + "current status: " + current + ". " + detail);
        }

        competition.setStatus(CompetitionStatus.CANCELLED);
        competition.setUpdatedAt(Instant.now(clock));
        Competition saved = competitionRepository.save(competition);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "COMPETITION_STATUS_UPDATED",
                "COMPETITION",
                saved.getId(),
                Map.of("previous_status", current.name(), "new_status", CompetitionStatus.CANCELLED.name())
        );
        // Flush so the persisted audit row and status change are visible within
        // the transaction before it commits (no-op when not injected in tests).
        if (entityManager != null) {
            entityManager.flush();
        }
        return saved;
    }

    private static boolean isCancelEligible(Competition competition) {
        CompetitionStatus status = competition.getStatus();
        if (status == CompetitionStatus.NOT_STARTED) {
            return true;
        }
        // PAUSED state: competition started but globally paused (a round was
        // paused after it started). Cancellation is safe here; in-progress
        // rounds are left untouched but no further actions are accepted.
        if (status == CompetitionStatus.ACTIVE && Boolean.TRUE.equals(competition.getGlobalPaused())) {
            return true;
        }
        return false;
    }

    /**
     * Create and initialize a new competition with four fresh rounds. Creation
     * is only allowed once no current competition blocks it; the previous
     * competition's lifecycle, results, leaderboard and history remain intact.
     */
    @Transactional
    public Competition createCompetition(String name, AdminUser actingAdmin) {
        return createCompetition(name, null, null, actingAdmin);
    }

    /**
     * Flexible competition creation. Admin chooses exactly which existing
     * teams participate and exactly which (existing and/or newly imported
     * master) questions are assigned to each round. Nothing is reused or
     * enrolled automatically; only selections passed here are attached.
     *
     * <p>Creation is a check-then-insert on the current competition, so the
     * whole operation first takes the transactional PostgreSQL advisory lock
     * {@link CompetitionRepository#acquireCompetitionCreationLock()} and only
     * then re-reads the current competition. Concurrent requests therefore
     * serialize: the first one creates, and every later one re-observes the
     * freshly committed competition under the same lock and is rejected by
     * the unchanged ended-competition rule instead of bypassing it.
     *
     * @param name competition name
     * @param teamIds ids of teams (existing and/or newly imported) to include;
     *                {@code null}/empty means no teams
     * @param questionAssignments per-round question ids keyed by round number
     *                (1..4); {@code null}/empty means no questions; when
     *                non-empty, every round must satisfy the approved
     *                3 EASY + 3 MEDIUM + 3 HARD distribution with no duplicate
     *                assignment anywhere in the competition
     * @param actingAdmin authenticated ACTIVE Admin
     */
    @Transactional
    public Competition createCompetition(
            String name,
            List<UUID> teamIds,
            Map<Integer, List<UUID>> questionAssignments,
            AdminUser actingAdmin
    ) {
        requireActiveAdmin(actingAdmin);
        String cleanName = name == null ? "" : name.trim();
        if (cleanName.isEmpty()) {
            throw new InvalidRequestException("Competition name is required");
        }
        if (cleanName.length() > 150) {
            throw new InvalidRequestException("Competition name must be 150 characters or fewer");
        }

        // Serialize creation (advisory lock first, then the state re-check):
        // without it two concurrent requests could both observe an ended
        // predecessor and both insert a current competition.
        competitionRepository.acquireCompetitionCreationLock();

        Optional<Competition> current = competitionRepository.findFirstByOrderByCreatedAtDesc();
        if (current.isPresent()) {
            CompetitionStatus currentStatus = current.get().getStatus();
            if (currentStatus != CompetitionStatus.COMPLETED
                    && currentStatus != CompetitionStatus.ARCHIVED
                    && currentStatus != CompetitionStatus.CANCELLED) {
                throw new InvalidStateTransitionException(
                        "A new competition can only be created after the current competition has ended "
                                + "(COMPLETED, ARCHIVED, or CANCELLED); current status: " + currentStatus);
            }
        }

        // ---- Teams: validate selections; no automatic enrollment. -----------
        List<UUID> selectedTeamIds = sanitizeIdList(teamIds, "teamIds");
        List<Team> selectedTeams = new ArrayList<>();
        for (UUID teamId : selectedTeamIds) {
            Team team = teamRepository.findById(teamId)
                    .orElseThrow(() -> new ResourceNotFoundException("Team not found: " + teamId));
            if (team.getStatus() != TeamStatus.ACTIVE) {
                throw new InvalidRequestException("Team is not ACTIVE and cannot participate: " + teamId);
            }
            selectedTeams.add(team);
        }

        // ---- Questions: validate selections + per-round distribution. -------
        Map<Integer, List<UUID>> assignments = normalizeAssignments(questionAssignments);
        boolean requireComplete = questionAssignments != null && !questionAssignments.isEmpty();
        Map<Integer, List<Question>> validatedByRound = new LinkedHashMap<>();
        if (!assignments.isEmpty() || requireComplete) {
            Set<UUID> seenQuestionIds = new HashSet<>();
            Set<Integer> roundNumbers = requireComplete
                    ? Set.of(1, 2, 3, 4)
                    : assignments.keySet();
            for (int roundNumber : roundNumbers) {
                List<UUID> ids = sanitizeIdList(assignments.get(roundNumber), "questionAssignments[" + roundNumber + "]");
                List<Question> roundQuestions = new ArrayList<>();
                for (UUID questionId : ids) {
                    Question question = questionRepository.findById(questionId)
                            .orElseThrow(() -> new ResourceNotFoundException("Question not found: " + questionId));
                    validatePlayableMainQuestion(question, questionId);
                    requireValidOptions(questionId);
                    if (!seenQuestionIds.add(questionId)) {
                        throw new InvalidRequestException(
                                "Duplicate question assignment; a question may only appear once per competition: "
                                        + questionId);
                    }
                    roundQuestions.add(question);
                }
                if (requireComplete || !ids.isEmpty()) {
                    validateRoundDistribution(roundNumber, roundQuestions);
                }
                validatedByRound.put(roundNumber, roundQuestions);
            }
            if (requireComplete) {
                // nothing further; all four rounds validated above
            }
        }

        // ---- Create competition + four fresh rounds. -----------------------
        Instant now = Instant.now(clock);
        Competition competition = new Competition();
        competition.setName(cleanName);
        competition.setStatus(CompetitionStatus.NOT_STARTED);
        competition.setGlobalPaused(false);
        competition.setCreatedAt(now);
        competition.setUpdatedAt(now);
        Competition saved = competitionRepository.save(competition);

        List<Round> rounds = new ArrayList<>(MAIN_ROUNDS.size());
        for (RoundTemplate template : MAIN_ROUNDS) {
            Round round = new Round();
            round.setCompetition(saved);
            round.setRoundNumber(template.roundNumber());
            round.setRoundName(template.roundName());
            round.setDurationSeconds(template.durationSeconds());
            round.setStatus(RoundStatus.READY);
            round.setCreatedAt(now);
            round.setUpdatedAt(now);
            rounds.add(round);
        }
        List<Round> savedRounds = roundRepository.saveAll(rounds);

        // ---- Competition membership: only Admin-selected teams. ------------
        for (Team team : selectedTeams) {
            competitionTeamRepository.save(new CompetitionTeam(saved, team, now));
        }

        // ---- Fresh participation + score records for Round 1. --------------
        Round firstRound = savedRounds == null || savedRounds.isEmpty()
                ? null
                : savedRounds.stream()
                        .filter(r -> r.getRoundNumber() != null && r.getRoundNumber() == 1)
                        .findFirst()
                        .orElse(savedRounds.get(0));
        if (firstRound != null) {
            for (Team team : selectedTeams) {
                if (roundParticipationRepository.findByRoundIdAndTeamId(firstRound.getId(), team.getId()).isEmpty()) {
                    roundParticipationRepository.save(new RoundParticipation(
                            firstRound, team, EligibilityStatus.ELIGIBLE, now, now));
                }
                if (roundScoreRepository.findByRoundIdAndTeamId(firstRound.getId(), team.getId()).isEmpty()) {
                    RoundScore score = new RoundScore();
                    score.setRound(firstRound);
                    score.setTeam(team);
                    score.setTotalPoints(0);
                    score.setCorrectAnswers(0);
                    score.setSubmittedAnswers(0);
                    score.setUpdatedAt(now);
                    roundScoreRepository.save(score);
                }
            }
        }

        // ---- Question assignments: only Admin-selected questions. ----------
        Map<Short, Round> roundByNumber = new LinkedHashMap<>();
        for (Round round : savedRounds == null ? List.<Round>of() : savedRounds) {
            if (round.getRoundNumber() != null) {
                roundByNumber.put(round.getRoundNumber(), round);
            }
        }
        int assignedQuestions = 0;
        for (Map.Entry<Integer, List<Question>> entry : validatedByRound.entrySet()) {
            Round round = roundByNumber.get((short) (int) entry.getKey());
            if (round == null) {
                continue;
            }
            for (Question question : entry.getValue()) {
                if (roundQuestionRepository.existsByRoundIdAndQuestionId(round.getId(), question.getId())) {
                    throw new InvalidStateTransitionException(
                            "Duplicate question assignment for round " + entry.getKey() + ": " + question.getId());
                }
                roundQuestionRepository.save(new RoundQuestion(round, question, now));
                assignedQuestions++;
            }
        }

        auditLogService.recordAdminEvent(
                actingAdmin,
                "COMPETITION_CREATED",
                "COMPETITION",
                saved.getId(),
                Map.of(
                        "name", cleanName,
                        "round_count", rounds.size(),
                        "team_count", selectedTeams.size(),
                        "question_count", assignedQuestions
                )
        );
        return saved;
    }

    private static List<UUID> sanitizeIdList(List<UUID> ids, String field) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<UUID> cleaned = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (UUID id : ids) {
            if (id == null) {
                throw new InvalidRequestException(field + " must not contain null ids");
            }
            if (!seen.add(id)) {
                throw new InvalidRequestException("Duplicate selection in " + field + ": " + id);
            }
            cleaned.add(id);
        }
        return cleaned;
    }

    private static Map<Integer, List<UUID>> normalizeAssignments(Map<Integer, List<UUID>> questionAssignments) {
        Map<Integer, List<UUID>> result = new LinkedHashMap<>();
        if (questionAssignments == null || questionAssignments.isEmpty()) {
            return result;
        }
        for (Map.Entry<Integer, List<UUID>> entry : questionAssignments.entrySet()) {
            Integer roundNumber = entry.getKey();
            if (roundNumber == null || roundNumber < 1 || roundNumber > 4) {
                throw new InvalidRequestException("Round number must be between 1 and 4; got: " + roundNumber);
            }
            result.put(roundNumber, entry.getValue() == null ? List.of() : entry.getValue());
        }
        return result;
    }

    private void requireValidOptions(UUID questionId) {
        List<QuestionOption> options = questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(questionId);
        if (options.size() != 4 || options.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count() != 1) {
            throw new InvalidRequestException(
                    "Question must have exactly 4 options and exactly 1 correct option before assignment: " + questionId);
        }
    }

    private static void validatePlayableMainQuestion(Question question, UUID questionId) {
        if (question.getQuestionScope() != QuestionScope.MAIN) {
            throw new InvalidRequestException("Only MAIN questions can be assigned to rounds: " + questionId);
        }
        if (question.getStatus() == QuestionStatus.ARCHIVED || question.getStatus() == QuestionStatus.DRAFT) {
            throw new InvalidRequestException(
                    "Question must be READY or PUBLISHED to assign; current status "
                            + question.getStatus() + ": " + questionId);
        }
        if (question.getDifficulty() == null || question.getPoints() == null) {
            throw new InvalidRequestException("Question difficulty/points are required: " + questionId);
        }
        int expectedPoints = switch (question.getDifficulty()) {
            case EASY -> 100;
            case MEDIUM -> 150;
            case HARD -> 200;
        };
        if (question.getPoints() != expectedPoints) {
            throw new InvalidRequestException(
                    "Question " + questionId + " has invalid points; expected " + expectedPoints
                            + " for " + question.getDifficulty());
        }
    }

    private void validateRoundDistribution(int roundNumber, List<Question> roundQuestions) {
        if (roundQuestions.size() != 9) {
            throw new InvalidRequestException(
                    "Round " + roundNumber + " must have exactly 9 questions (found " + roundQuestions.size() + ")");
        }
        Map<QuestionDifficulty, Integer> counts = new EnumMap<>(QuestionDifficulty.class);
        for (Question question : roundQuestions) {
            counts.merge(question.getDifficulty(), 1, Integer::sum);
        }
        int easy = counts.getOrDefault(QuestionDifficulty.EASY, 0);
        int medium = counts.getOrDefault(QuestionDifficulty.MEDIUM, 0);
        int hard = counts.getOrDefault(QuestionDifficulty.HARD, 0);
        if (easy != 3 || medium != 3 || hard != 3) {
            throw new InvalidRequestException(
                    "Round " + roundNumber + " must have 3 EASY, 3 MEDIUM, and 3 HARD questions (found "
                            + easy + " EASY, " + medium + " MEDIUM, " + hard + " HARD)");
        }
    }

    /**
     * Return validation errors for a proposed selection without creating
     * anything. Same checks as {@link #createCompetition(String, List, Map, AdminUser)};
     * shared for Admin final-review validation.
     */
    @Transactional(readOnly = true)
    public List<String> validateQuestionAssignments(Map<Integer, List<UUID>> questionAssignments) {
        List<String> errors = new ArrayList<>();
        Map<Integer, List<UUID>> assignments = normalizeAssignments(questionAssignments);
        if (assignments.isEmpty()) {
            errors.add("No question assignments provided");
            return errors;
        }
        Set<UUID> seen = new HashSet<>();
        for (int roundNumber = 1; roundNumber <= 4; roundNumber++) {
            List<UUID> ids;
            try {
                ids = sanitizeIdList(assignments.get(roundNumber), "questionAssignments[" + roundNumber + "]");
            } catch (InvalidRequestException e) {
                errors.add(e.getMessage());
                ids = List.of();
            }
            List<Question> roundQuestions = new ArrayList<>();
            for (UUID id : ids) {
                Question question = questionRepository.findById(id).orElse(null);
                if (question == null) {
                    errors.add("Round " + roundNumber + ": question not found: " + id);
                    continue;
                }
                try {
                    validatePlayableMainQuestion(question, id);
                } catch (InvalidRequestException e) {
                    errors.add("Round " + roundNumber + ": " + e.getMessage());
                    continue;
                }
                if (!seen.add(id)) {
                    errors.add("Round " + roundNumber + ": duplicate question assignment; already used in this competition: " + id);
                }
                roundQuestions.add(question);
            }
            try {
                validateRoundDistribution(roundNumber, roundQuestions);
            } catch (InvalidRequestException e) {
                errors.add(e.getMessage());
            }
        }
        return errors;
    }

    @Transactional
    public Competition updateStatus(UUID competitionId, CompetitionStatus newStatus, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (competitionId == null) {
            throw new InvalidRequestException("competitionId must not be null");
        }
        if (newStatus == null) {
            throw new InvalidRequestException("newStatus must not be null");
        }

        // Acquire transaction-level advisory lock to serialize with competition deletions.
        // This prevents concurrent endCompetition/archiveCompetition from intervening
        // between the deletion's validation and execution, and vice versa.
        competitionRepository.acquireCompetitionDeletionLock();

        Competition competition = competitionRepository.findById(competitionId)
                .orElseThrow(() -> new ResourceNotFoundException("Competition not found: " + competitionId));

        CompetitionStatus current = competition.getStatus();
        if (!isValidTransition(current, newStatus)) {
            throw new InvalidStateTransitionException(
                    "Invalid competition status transition: " + current + " -> " + newStatus);
        }
        if (newStatus == CompetitionStatus.COMPLETED) {
            requireCompletionPrerequisites(competitionId);
        }

        competition.setStatus(newStatus);
        competition.setUpdatedAt(Instant.now(clock));
        Competition saved = competitionRepository.save(competition);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "COMPETITION_STATUS_UPDATED",
                "COMPETITION",
                saved.getId(),
                Map.of("previous_status", current.name(), "new_status", newStatus.name())
        );
        return saved;
    }

    /**
     * Completion must not bypass round completion or Super Over resolution.
     * All configured rounds must be fully published, and no tie-break may still
     * be waiting, active, or paused.
     */
    private void requireCompletionPrerequisites(UUID competitionId) {
        List<Round> rounds = roundRepository.findByCompetitionIdOrderByRoundNumberAsc(competitionId);
        for (Round round : rounds) {
            if (round.getStatus() != RoundStatus.RESULTS_PUBLISHED) {
                String roundLabel = round.getRoundNumber() == null
                        ? "A round"
                        : "Round " + round.getRoundNumber();
                throw new InvalidStateTransitionException(
                        roundLabel + " must be RESULTS_PUBLISHED before the competition can be completed; current status: "
                                + round.getStatus());
            }
        }

        List<TieBreak> tieBreaks = tieBreakRepository.findByCompetitionId(competitionId);
        for (TieBreak tieBreak : tieBreaks) {
            TieBreakStatus status = tieBreak.getStatus();
            if (status == TieBreakStatus.READY || status == TieBreakStatus.ACTIVE || status == TieBreakStatus.PAUSED
                    || status == TieBreakStatus.UNRESOLVED) {
                throw new InvalidStateTransitionException(
                        "The Super Over must be resolved before the competition can be completed; current status: " + status);
            }
        }
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null || actingAdmin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }

    private static boolean isValidTransition(CompetitionStatus current, CompetitionStatus target) {
        return (current == CompetitionStatus.NOT_STARTED && target == CompetitionStatus.ACTIVE)
                || (current == CompetitionStatus.ACTIVE && target == CompetitionStatus.COMPLETED)
                || (current == CompetitionStatus.COMPLETED && target == CompetitionStatus.ARCHIVED);
    }

    private record RoundTemplate(short roundNumber, String roundName, int durationSeconds) {
    }
}
