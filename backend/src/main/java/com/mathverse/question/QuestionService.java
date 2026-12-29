package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.audit.AuditLogService;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.round.Round;
import com.mathverse.round.RoundQuestion;
import com.mathverse.round.RoundQuestionRepository;
import com.mathverse.round.RoundRepository;
import com.mathverse.round.RoundStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class QuestionService {

    private static final int SUPER_OVER_MAX_QUESTIONS = 5;
    private static final int MAIN_ROUND_REQUIRED_PER_DIFFICULTY = 3;
    private static final int MAIN_ROUND_TOTAL_QUESTIONS = 9;
    private static final int MAX_MEDIA_URL_LENGTH = 2048;
    private static final int MAX_MEDIA_ALT_TEXT_LENGTH = 500;

    private final QuestionRepository questionRepository;
    private final QuestionOptionRepository questionOptionRepository;
    private final RoundRepository roundRepository;
    private final RoundQuestionRepository roundQuestionRepository;
    private final AuditLogService auditLogService;
    private final Clock clock;

    @Autowired
    public QuestionService(
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            RoundRepository roundRepository,
            RoundQuestionRepository roundQuestionRepository,
            AuditLogService auditLogService
    ) {
        this(questionRepository, questionOptionRepository, roundRepository, roundQuestionRepository,
                auditLogService, Clock.systemUTC());
    }

    public QuestionService(
            QuestionRepository questionRepository,
            QuestionOptionRepository questionOptionRepository,
            RoundRepository roundRepository,
            RoundQuestionRepository roundQuestionRepository,
            AuditLogService auditLogService,
            Clock clock
    ) {
        this.questionRepository = Objects.requireNonNull(questionRepository, "questionRepository must not be null");
        this.questionOptionRepository = Objects.requireNonNull(questionOptionRepository, "questionOptionRepository must not be null");
        this.roundRepository = Objects.requireNonNull(roundRepository, "roundRepository must not be null");
        this.roundQuestionRepository = Objects.requireNonNull(roundQuestionRepository, "roundQuestionRepository must not be null");
        this.auditLogService = Objects.requireNonNull(auditLogService, "auditLogService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }



    @Transactional
    public Question createQuestion(QuestionInput input, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        validateQuestionInput(input);

        Round round = resolveRound(input.questionScope(), input.roundId());
        if (input.questionScope() == QuestionScope.SUPER_OVER) {
            questionRepository.acquireSuperOverBankLock();
            long activeSuperOverCount = questionRepository.findByQuestionScope(QuestionScope.SUPER_OVER).stream()
                    .filter(q -> q.getStatus() != QuestionStatus.ARCHIVED)
                    .count();
            if (activeSuperOverCount >= SUPER_OVER_MAX_QUESTIONS) {
                throw new InvalidStateTransitionException("Super Over question bank cannot exceed 5 active questions");
            }
        }

        Instant now = Instant.now(clock);
        Question question = new Question();
        applyQuestionFields(question, input);
        // Legacy/admin provenance hint only; actual per-competition assignment
        // lives in round_questions and a question can be assigned anywhere.
        question.setRound(round);
        question.setStatus(QuestionStatus.DRAFT);
        question.setCreatedBy(actingAdmin);
        question.setUpdatedBy(actingAdmin);
        question.setCreatedAt(now);
        question.setUpdatedAt(now);

        Question saved = questionRepository.save(question);
        saveOptions(saved, input.options(), now);

        // Optional convenience: a MAIN question created with an explicit roundId
        // is also assigned to that round. Question master records remain
        // independent of any individual competition.
        if (input.questionScope() == QuestionScope.MAIN && round != null
                && !roundQuestionRepository.existsByRoundIdAndQuestionId(round.getId(), saved.getId())) {
            roundQuestionRepository.save(new RoundQuestion(round, saved, now));
        }

        auditLogService.recordAdminEvent(
                actingAdmin,
                "QUESTION_CREATED",
                "QUESTION",
                saved.getId(),
                Map.of("scope", saved.getQuestionScope().name(), "difficulty", saved.getDifficulty().name())
        );
        return saved;
    }

    @Transactional
    public Question updateDraftQuestion(UUID questionId, QuestionInput input, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (questionId == null) {
            throw new InvalidRequestException("questionId must not be null");
        }
        validateQuestionInput(input);

        Question question = questionRepository.findById(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found: " + questionId));

        if (question.getStatus() == QuestionStatus.PUBLISHED || question.getStatus() == QuestionStatus.ARCHIVED) {
            throw new InvalidStateTransitionException("Published or archived questions cannot be edited");
        }

        Round round = resolveRound(input.questionScope(), input.roundId());
        Instant now = Instant.now(clock);
        applyQuestionFields(question, input);
        question.setStatus(QuestionStatus.DRAFT);
        question.setUpdatedBy(actingAdmin);
        question.setUpdatedAt(now);

        Question saved = questionRepository.save(question);
        List<QuestionOption> existingOptions = questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(saved.getId());
        if (!existingOptions.isEmpty()) {
            questionOptionRepository.deleteAll(existingOptions);
            questionOptionRepository.flush();
        }
        saveOptions(saved, input.options(), now);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "QUESTION_UPDATED",
                "QUESTION",
                saved.getId(),
                Map.of("scope", saved.getQuestionScope().name(), "difficulty", saved.getDifficulty().name())
        );
        return saved;
    }

    @Transactional
    public Question markReady(UUID questionId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (questionId == null) {
            throw new InvalidRequestException("questionId must not be null");
        }

        Question question = questionRepository.findById(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found: " + questionId));

        if (question.getStatus() != QuestionStatus.DRAFT) {
            throw new InvalidStateTransitionException("Only DRAFT questions can be marked READY");
        }

        List<QuestionOption> options = questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(questionId);
        if (options.size() != 4 || options.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count() != 1) {
            throw new InvalidStateTransitionException("Question must have 4 options and exactly 1 correct option before READY");
        }

        question.setStatus(QuestionStatus.READY);
        question.setUpdatedBy(actingAdmin);
        question.setUpdatedAt(Instant.now(clock));
        Question saved = questionRepository.save(question);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "QUESTION_READY",
                "QUESTION",
                saved.getId(),
                Map.of("scope", saved.getQuestionScope().name())
        );
        return saved;
    }

    /**
     * Mark a PUBLISHED Super Over question back to READY.
     * Allows admin to unbundle published questions so the five-question bank
     * can be rebalanced (1–2 PUBLISHED, remaining READY).
     */
    @Transactional
    public Question markPublishedBackToReady(UUID questionId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (questionId == null) {
            throw new InvalidRequestException("questionId must not be null");
        }

        Question question = questionRepository.findById(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found: " + questionId));

        if (question.getStatus() != QuestionStatus.PUBLISHED) {
            throw new InvalidStateTransitionException("Only PUBLISHED questions can be moved back to READY");
        }

        // Super Over questions must be HARD with zero points; other scopes are permitted
        // since this is a generic status transition, but we still verify basic validity.
        List<QuestionOption> options = questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(questionId);
        if (options.size() != 4 || options.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count() != 1) {
            throw new InvalidStateTransitionException("Question must have 4 options and exactly 1 correct option");
        }

        question.setStatus(QuestionStatus.READY);
        question.setUpdatedBy(actingAdmin);
        question.setUpdatedAt(Instant.now(clock));
        Question saved = questionRepository.save(question);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "QUESTION_PUBLISHED_BACK_TO_READY",
                "QUESTION",
                saved.getId(),
                Map.of("scope", saved.getQuestionScope().name())
        );
        return saved;
    }

    @Transactional
    public Question archiveQuestion(UUID questionId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (questionId == null) {
            throw new InvalidRequestException("questionId must not be null");
        }

        // 1. Acquire existing round lifecycle advisory lock 900002
        //    (serializes with scheduler closeExpiredRounds and other round lifecycle ops)
        roundRepository.acquireRoundWriteLock();

        // 2. Lock the question row using PESSIMISTIC_WRITE
        Question question = questionRepository.findByIdForUpdate(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found: " + questionId));

        // 3. Check assignments through round_questions (source of truth)
        List<RoundQuestion> assignments = roundQuestionRepository.findByQuestionId(questionId);

        // 4. Reject archival if ANY assigned round is ACTIVE or PAUSED
        for (RoundQuestion assignment : assignments) {
            UUID roundId = assignment.getRound().getId();
            Round round = roundRepository.findById(roundId)
                    .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId));
            if (round.getStatus() == RoundStatus.ACTIVE
                    || round.getStatus() == RoundStatus.PAUSED) {
                throw new InvalidStateTransitionException(
                        "Cannot archive question: question is assigned to round " + roundId
                                + " which is " + round.getStatus());
            }
        }

        // 5. Preserve existing archival behavior, authorization and audit logging otherwise
        question.setStatus(QuestionStatus.ARCHIVED);
        question.setUpdatedBy(actingAdmin);
        question.setUpdatedAt(Instant.now(clock));
        Question saved = questionRepository.save(question);

        auditLogService.recordAdminEvent(
                actingAdmin,
                "QUESTION_ARCHIVED",
                "QUESTION",
                saved.getId(),
                Map.of("scope", saved.getQuestionScope().name())
        );
        return saved;
    }

    @Transactional
    public List<Question> publishMainRoundQuestions(UUID roundId, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        if (roundId == null) {
            throw new InvalidRequestException("roundId must not be null");
        }

        validateMainRoundDistribution(roundId);
        List<Question> roundQuestions = questionRepository.findByRoundId(roundId).stream()
                .filter(q -> q.getQuestionScope() == QuestionScope.MAIN)
                .filter(q -> q.getStatus() == QuestionStatus.READY || q.getStatus() == QuestionStatus.PUBLISHED)
                .toList();
        Instant now = Instant.now(clock);
        for (Question q : roundQuestions) {
            if (q.getStatus() == QuestionStatus.READY) {
                q.setStatus(QuestionStatus.PUBLISHED);
                q.setUpdatedBy(actingAdmin);
                q.setUpdatedAt(now);
                questionRepository.save(q);
            }
        }

        auditLogService.recordAdminEvent(
                actingAdmin,
                "QUESTION_PUBLISHED",
                "ROUND",
                roundId,
                Map.of("scope", QuestionScope.MAIN.name(), "published_count", roundQuestions.size())
        );
        return roundQuestions;
    }

    @Transactional
    public List<Question> publishSuperOverQuestions(List<UUID> questionIds, AdminUser actingAdmin) {
        requireActiveAdmin(actingAdmin);
        questionRepository.acquireSuperOverBankLock();

        List<Question> readySuperOver = questionRepository.findByQuestionScopeAndStatus(
                QuestionScope.SUPER_OVER, QuestionStatus.READY
        );
        for (Question q : readySuperOver) {
            if (q.getDifficulty() != QuestionDifficulty.HARD || !Integer.valueOf(0).equals(q.getPoints())) {
                throw new InvalidStateTransitionException("Prepared Super Over questions must be HARD with a zero question-bank point value");
            }
        }
        // Validate each selected question has 4 options and exactly 1 correct answer
        // (consistent with markReady() and getPreparedSuperOverQuestions())
        for (Question q : readySuperOver) {
            List<QuestionOption> options = questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(q.getId());
            if (options.size() != 4 || options.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count() != 1) {
                throw new InvalidStateTransitionException(
                        "Super Over question must have 4 options and exactly 1 correct option before publication");
            }
        }
        if (questionIds == null || questionIds.isEmpty() || questionIds.size() > 2
                || questionIds.stream().anyMatch(Objects::isNull)
                || new HashSet<>(questionIds).size() != questionIds.size()) {
            throw new InvalidRequestException("Select one or two distinct prepared Super Over question IDs");
        }
        // Verify each selected question exists and is still READY
        Set<UUID> readyIds = readySuperOver.stream().map(Question::getId).collect(java.util.stream.Collectors.toSet());
        if (!readyIds.containsAll(questionIds)) {
            throw new InvalidRequestException("Selected questions must be from the prepared Super Over questions");
        }
        List<Question> selected = questionIds.stream()
                .map(id -> readySuperOver.stream().filter(q -> id.equals(q.getId())).findFirst().orElseThrow())
                .toList();

        Instant now = Instant.now(clock);
        for (Question q : selected) {
            q.setStatus(QuestionStatus.PUBLISHED);
            q.setUpdatedBy(actingAdmin);
            q.setUpdatedAt(now);
            questionRepository.save(q);
        }

        auditLogService.recordAdminEvent(
                actingAdmin,
                "QUESTION_PUBLISHED",
                "SUPER_OVER",
                null,
                Map.of("scope", QuestionScope.SUPER_OVER.name(), "published_count", selected.size())
        );
        return selected;
    }

    @Transactional(readOnly = true)
    public void validateMainRoundDistribution(UUID roundId) {
        if (roundId == null) {
            throw new InvalidRequestException("roundId must not be null");
        }
        List<Question> readyQuestions = questionRepository.findByRoundId(roundId).stream()
                .filter(q -> q.getQuestionScope() == QuestionScope.MAIN)
                .filter(q -> q.getStatus() == QuestionStatus.READY || q.getStatus() == QuestionStatus.PUBLISHED)
                .toList();
        if (readyQuestions.size() != MAIN_ROUND_TOTAL_QUESTIONS) {
            throw new InvalidStateTransitionException("Main round must have exactly 9 READY questions");
        }
        long easy = readyQuestions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.EASY).count();
        long medium = readyQuestions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.MEDIUM).count();
        long hard = readyQuestions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.HARD).count();
        if (easy != MAIN_ROUND_REQUIRED_PER_DIFFICULTY
                || medium != MAIN_ROUND_REQUIRED_PER_DIFFICULTY
                || hard != MAIN_ROUND_REQUIRED_PER_DIFFICULTY) {
            throw new InvalidStateTransitionException("Main round must have 3 EASY, 3 MEDIUM, and 3 HARD READY questions");
        }
    }

    /** All independent question master records (optionally scope); nothing is auto-assigned. */
    @Transactional(readOnly = true)
    public List<AdminQuestionView> listAdminQuestions(QuestionScope questionScope) {
        return questionRepository.findByQuestionScope(
                        questionScope == null ? QuestionScope.MAIN : questionScope).stream()
                .map(this::toAdminQuestionView)
                .toList();
    }

    @Transactional(readOnly = true)
    public AdminQuestionView getAdminQuestion(UUID questionId) {
        if (questionId == null) {
            throw new InvalidRequestException("questionId must not be null");
        }
        Question question = questionRepository.findById(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found: " + questionId));
        return toAdminQuestionView(question);
    }

    @Transactional(readOnly = true)
    public List<AdminQuestionView> getAdminQuestionsForRound(UUID roundId) {
        if (roundId == null) {
            throw new InvalidRequestException("roundId must not be null");
        }
        if (roundRepository.findById(roundId).isEmpty()) {
            throw new ResourceNotFoundException("Round not found: " + roundId);
        }
        return questionRepository.findByRoundId(roundId).stream()
                .map(this::toAdminQuestionView)
                .toList();
    }

    /**
     * Admin-only discovery of prepared Super Over questions: scope
     * {@code SUPER_OVER}, status {@code READY} or {@code PUBLISHED}. Returns
     * eligible prepared questions with the fields needed to display and select
     * one or two for publication; correct answers are never exposed. PUBLISHED
     * questions are included so the Admin can move them back to READY for
     * rebalancing the five-question bank. Selection and publication reuse
     * {@link #publishSuperOverQuestions(List, AdminUser)} unchanged. Ordered by
     * creation time ascending then id ascending.
     */
    @Transactional(readOnly = true)
    public List<SuperOverPreparedQuestionView> getPreparedSuperOverQuestions() {
        List<Question> ready = questionRepository.findByQuestionScopeAndStatus(
                QuestionScope.SUPER_OVER, QuestionStatus.READY);
        List<Question> published = questionRepository.findByQuestionScopeAndStatus(
                QuestionScope.SUPER_OVER, QuestionStatus.PUBLISHED);
        List<Question> all = new ArrayList<>();
        all.addAll(ready);
        all.addAll(published);
        all.sort(Comparator
                .comparing(Question::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Question::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        List<SuperOverPreparedQuestionView> eligible = new ArrayList<>();
        for (Question question : all) {
            // Only eligible prepared questions: HARD, zero point-bank value,
            // four options, exactly one correct key, scope/status already filtered.
            if (question.getDifficulty() != QuestionDifficulty.HARD
                    || !Integer.valueOf(0).equals(question.getPoints())) {
                continue;
            }
            List<QuestionOption> rawOptions = questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(question.getId());
            if (rawOptions.size() != 4
                    || rawOptions.stream().filter(o -> Boolean.TRUE.equals(o.getIsCorrect())).count() != 1) {
                continue;
            }
            eligible.add(toSuperOverPreparedQuestionView(question, rawOptions));
        }
        return List.copyOf(eligible);
    }

    private SuperOverPreparedQuestionView toSuperOverPreparedQuestionView(Question question, List<QuestionOption> rawOptions) {
        List<TeamQuestionView.TeamQuestionOptionView> options = rawOptions.stream()
                .map(opt -> new TeamQuestionView.TeamQuestionOptionView(
                        opt.getId(),
                        opt.getOptionLabel(),
                        opt.getOptionText(),
                        opt.getContentFormat(),
                        opt.getMediaUrl(),
                        opt.getMediaAltText()
                ))
                .toList();
        return new SuperOverPreparedQuestionView(
                question.getId(),
                question.getQuestionScope(),
                question.getQuestionText(),
                question.getContentFormat(),
                question.getMediaUrl(),
                question.getMediaAltText(),
                question.getDifficulty(),
                question.getPoints(),
                question.getStatus(),
                question.getCreatedAt(),
                options
        );
    }

    @Transactional(readOnly = true)
    public QuestionValidationResult validateRoundQuestions(UUID roundId) {
        if (roundId == null) {
            throw new InvalidRequestException("roundId must not be null");
        }
        if (roundRepository.findById(roundId).isEmpty()) {
            throw new ResourceNotFoundException("Round not found: " + roundId);
        }

        List<String> errors = new ArrayList<>();

        List<Question> readyQuestions = questionRepository.findByRoundId(roundId).stream()
                .filter(q -> q.getQuestionScope() == QuestionScope.MAIN)
                .filter(q -> q.getStatus() == QuestionStatus.READY)
                .toList();

        if (readyQuestions.size() != MAIN_ROUND_TOTAL_QUESTIONS) {
            errors.add("Main round must have exactly 9 READY questions (found " + readyQuestions.size() + ")");
        }
        long easy = readyQuestions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.EASY).count();
        long medium = readyQuestions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.MEDIUM).count();
        long hard = readyQuestions.stream().filter(q -> q.getDifficulty() == QuestionDifficulty.HARD).count();
        if (easy != MAIN_ROUND_REQUIRED_PER_DIFFICULTY
                || medium != MAIN_ROUND_REQUIRED_PER_DIFFICULTY
                || hard != MAIN_ROUND_REQUIRED_PER_DIFFICULTY) {
            errors.add("Main round must have 3 EASY, 3 MEDIUM, and 3 HARD READY questions (found "
                    + easy + " EASY, " + medium + " MEDIUM, " + hard + " HARD)");
        }

        for (Question question : readyQuestions) {
            collectQuestionErrors(question, roundId, errors);
        }

        return new QuestionValidationResult(roundId, errors.isEmpty(), List.copyOf(errors));
    }

    private void collectQuestionErrors(Question question, UUID roundId, List<String> errors) {
        String prefix = "Question " + question.getId() + ": ";

        if (!roundQuestionRepository.existsByRoundIdAndQuestionId(roundId, question.getId())) {
            errors.add(prefix + "question must belong to round " + roundId);
        }
        if (question.getQuestionScope() != QuestionScope.MAIN) {
            errors.add(prefix + "questionScope must be MAIN");
        }
        if (question.getQuestionText() == null || question.getQuestionText().isBlank()) {
            errors.add(prefix + "questionText must not be blank");
        }
        if (question.getContentFormat() == null) {
            errors.add(prefix + "contentFormat must not be null");
        }
        if (question.getDifficulty() == null) {
            errors.add(prefix + "difficulty must not be null");
        } else if (question.getPoints() == null) {
            errors.add(prefix + "points must not be null");
        } else {
            int expectedPoints = switch (question.getDifficulty()) {
                case EASY -> 100;
                case MEDIUM -> 150;
                case HARD -> 200;
            };
            if (question.getPoints() != expectedPoints) {
                errors.add(prefix + question.getDifficulty() + " question must have " + expectedPoints + " points");
            }
        }

        List<QuestionOption> options = questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(question.getId());
        if (options.size() != 4) {
            errors.add(prefix + "question must have exactly 4 options (found " + options.size() + ")");
        } else {
            Set<OptionLabel> labels = EnumSet.noneOf(OptionLabel.class);
            long correctCount = 0;
            for (QuestionOption opt : options) {
                if (opt.getOptionLabel() == null) {
                    errors.add(prefix + "option label must not be null");
                } else if (!labels.add(opt.getOptionLabel())) {
                    errors.add(prefix + "duplicate option label: " + opt.getOptionLabel());
                }
                if (opt.getOptionText() == null || opt.getOptionText().isBlank()) {
                    errors.add(prefix + "option " + opt.getOptionLabel() + " text must not be blank");
                }
                if (opt.getContentFormat() == null) {
                    errors.add(prefix + "option " + opt.getOptionLabel() + " contentFormat must not be null");
                }
                if (opt.getQuestion() == null || !question.getId().equals(opt.getQuestion().getId())) {
                    errors.add(prefix + "option " + opt.getOptionLabel() + " must belong to the question");
                }
                if (Boolean.TRUE.equals(opt.getIsCorrect())) {
                    correctCount++;
                }
            }
            if (labels.size() < 4 && options.size() == 4) {
                errors.add(prefix + "options must include labels A, B, C, and D");
            }
            if (correctCount != 1) {
                errors.add(prefix + "question must have exactly 1 correct option (found " + correctCount + ")");
            }
        }
    }

    private AdminQuestionView toAdminQuestionView(Question question) {
        List<AdminQuestionView.AdminQuestionOptionView> options =
                questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(question.getId()).stream()
                        .map(opt -> new AdminQuestionView.AdminQuestionOptionView(
                                opt.getId(),
                                opt.getOptionLabel(),
                                opt.getOptionText(),
                                opt.getContentFormat(),
                                opt.getMediaUrl(),
                                opt.getMediaAltText(),
                                Boolean.TRUE.equals(opt.getIsCorrect())
                        ))
                        .toList();
        return new AdminQuestionView(
                question.getId(),
                question.getRound() == null ? null : question.getRound().getId(),
                question.getQuestionScope(),
                question.getQuestionText(),
                question.getExplanation(),
                question.getContentFormat(),
                question.getMediaUrl(),
                question.getMediaAltText(),
                question.getDifficulty(),
                question.getPoints(),
                question.getStatus(),
                question.getCreatedAt(),
                question.getUpdatedAt(),
                options
        );
    }

    @Transactional(readOnly = true)
    public List<TeamQuestionView> getPublishedQuestionsForTeam(UUID roundId) {
        if (roundId == null) {
            throw new InvalidRequestException("roundId must not be null");
        }
        return questionRepository.findByRoundIdAndStatusOrderByCreatedAtAscIdAsc(
                        roundId, QuestionStatus.PUBLISHED).stream()
                .map(q -> new TeamQuestionView(
                        q.getId(),
                        q.getQuestionScope(),
                        q.getQuestionText(),
                        q.getContentFormat(),
                        q.getMediaUrl(),
                        q.getMediaAltText(),
                        q.getDifficulty(),
                        q.getPoints(),
                        questionOptionRepository.findByQuestionIdOrderByOptionLabelAsc(q.getId()).stream()
                                .map(opt -> new TeamQuestionView.TeamQuestionOptionView(
                                        opt.getId(),
                                        opt.getOptionLabel(),
                                        opt.getOptionText(),
                                        opt.getContentFormat(),
                                        opt.getMediaUrl(),
                                        opt.getMediaAltText()
                                ))
                                .toList()
                ))
                .toList();
    }

    private Round resolveRound(QuestionScope scope, UUID roundId) {
        if (scope == QuestionScope.MAIN) {
            // Questions are independent master records. An explicit roundId
            // (optional) additionally assigns the new question to that round;
            // it does not bind the master record to a single competition.
            if (roundId == null) {
                return null;
            }
            return roundRepository.findById(roundId)
                    .orElseThrow(() -> new ResourceNotFoundException("Round not found: " + roundId));
        }
        if (roundId != null) {
            throw new InvalidRequestException("SUPER_OVER questions must not reference a roundId");
        }
        return null;
    }

    private static void validateQuestionInput(QuestionInput input) {
        if (input == null) {
            throw new InvalidRequestException("QuestionInput must not be null");
        }
        if (input.questionScope() == null) {
            throw new InvalidRequestException("questionScope must not be null");
        }
        if (input.contentFormat() == null) {
            throw new InvalidRequestException("contentFormat must not be null");
        }
        if (input.difficulty() == null) {
            throw new InvalidRequestException("difficulty must not be null");
        }
        if (input.points() == null) {
            throw new InvalidRequestException("points must not be null");
        }
        if (input.questionText() == null || input.questionText().isBlank()) {
            throw new InvalidRequestException("questionText must not be blank");
        }
        normalizeMediaUrl(input.mediaUrl());
        normalizeMediaAltText(input.mediaAltText());

        if (input.questionScope() == QuestionScope.MAIN) {
            int expectedPoints = switch (input.difficulty()) {
                case EASY -> 100;
                case MEDIUM -> 150;
                case HARD -> 200;
            };
            if (input.points() != expectedPoints) {
                throw new InvalidRequestException("MAIN " + input.difficulty() + " question must have " + expectedPoints + " points");
            }
        } else {
            if (input.difficulty() != QuestionDifficulty.HARD || input.points() != 0) {
                throw new InvalidRequestException("SUPER_OVER questions must be HARD with 0 points");
            }
        }

        List<QuestionInput.QuestionOptionInput> options = input.options();
        if (options == null || options.size() != 4) {
            throw new InvalidRequestException("Question must have exactly 4 options");
        }
        Set<OptionLabel> labels = EnumSet.noneOf(OptionLabel.class);
        long correctCount = 0;
        for (QuestionInput.QuestionOptionInput opt : options) {
            if (opt == null || opt.optionLabel() == null || opt.contentFormat() == null
                    || opt.optionText() == null || opt.optionText().isBlank()) {
                throw new InvalidRequestException("Each option must have label, contentFormat, and non-blank optionText");
            }
            normalizeMediaUrl(opt.mediaUrl());
            normalizeMediaAltText(opt.mediaAltText());
            if (!labels.add(opt.optionLabel())) {
                throw new InvalidRequestException("Duplicate option label: " + opt.optionLabel());
            }
            if (opt.isCorrect()) {
                correctCount++;
            }
        }
        if (correctCount != 1) {
            throw new InvalidRequestException("Question must have exactly 1 correct option");
        }
    }

    private static void applyQuestionFields(Question question, QuestionInput input) {
        question.setQuestionScope(input.questionScope());
        question.setQuestionText(input.questionText().trim());
        question.setContentFormat(input.contentFormat());
        question.setMediaUrl(normalizeMediaUrl(input.mediaUrl()));
        question.setMediaAltText(normalizeMediaAltText(input.mediaAltText()));
        question.setDifficulty(input.difficulty());
        question.setPoints(input.points());
    }

    private void saveOptions(Question question, List<QuestionInput.QuestionOptionInput> options, Instant now) {
        for (QuestionInput.QuestionOptionInput optInput : options) {
            QuestionOption option = new QuestionOption();
            option.setQuestion(question);
            option.setOptionLabel(optInput.optionLabel());
            option.setOptionText(optInput.optionText().trim());
            option.setContentFormat(optInput.contentFormat());
            option.setMediaUrl(normalizeMediaUrl(optInput.mediaUrl()));
            option.setMediaAltText(normalizeMediaAltText(optInput.mediaAltText()));
            option.setIsCorrect(optInput.isCorrect());
            option.setCreatedAt(now);
            questionOptionRepository.save(option);
        }
    }

    static String normalizeMediaUrl(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return null;
        }
        String value = rawValue.trim();
        if (value.length() > MAX_MEDIA_URL_LENGTH) {
            throw new InvalidRequestException("mediaUrl must not exceed 2048 characters");
        }

        if (value.startsWith(QuestionImageService.PUBLIC_PATH_PREFIX)) {
            String imageId = value.substring(QuestionImageService.PUBLIC_PATH_PREFIX.length());
            try {
                UUID.fromString(imageId);
            } catch (IllegalArgumentException e) {
                throw new InvalidRequestException("Uploaded image URL is invalid");
            }
            return value;
        }

        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("mediaUrl must be a valid HTTP(S) image URL or uploaded image");
        }
        String scheme = uri.getScheme();
        boolean httpScheme = scheme != null
                && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
        if (!httpScheme || uri.getHost() == null || uri.getHost().isBlank() || uri.getUserInfo() != null) {
            throw new InvalidRequestException("mediaUrl must be a valid HTTP(S) image URL or uploaded image");
        }
        return value;
    }

    static String normalizeMediaAltText(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return null;
        }
        String value = rawValue.trim();
        if (value.length() > MAX_MEDIA_ALT_TEXT_LENGTH) {
            throw new InvalidRequestException("mediaAltText must not exceed 500 characters");
        }
        return value;
    }

    private static void requireActiveAdmin(AdminUser actingAdmin) {
        if (actingAdmin == null || actingAdmin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
    }
}
