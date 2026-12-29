package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ConflictException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Admin-only question management API.
 * <p>
 * Endpoints (API Specification v1.2, section 7.4; route shapes follow
 * {@link com.mathverse.round.RoundController} admin conventions):
 * <ul>
 *   <li>{@code POST /api/v1/admin/questions} - create a DRAFT question</li>
 *   <li>{@code POST /api/v1/admin/rounds/{roundId}/questions} - create a DRAFT question in a round
 *       (see {@link AdminRoundQuestionController})</li>
 *   <li>{@code PUT /api/v1/admin/questions/{questionId}} - update a DRAFT question</li>
 *   <li>{@code PATCH /api/v1/admin/questions/{questionId}} - update a question where its lifecycle permits</li>
 *   <li>{@code GET /api/v1/admin/rounds/{roundId}/questions} - admin questions + options + answer keys
 *       (see {@link AdminRoundQuestionController})</li>
 *   <li>{@code POST /api/v1/admin/rounds/{roundId}/validate-questions} - readiness checks
 *       (see {@link AdminRoundQuestionController})</li>
 *   <li>{@code POST /api/v1/admin/questions/{questionId}/ready} - mark DRAFT question READY</li>
 *   <li>{@code GET /api/v1/admin/questions/super-over/prepared} - list prepared READY SUPER_OVER questions
 *       (no answer keys); Admin selects one or two for publish</li>
 *   <li>{@code POST /api/v1/admin/questions/publish-super-over} - publish Super Over questions
 *       (manual Super Over verification in {@code SuperOverService} is unaffected)</li>
 *   <li>{@code DELETE /api/v1/admin/questions/{questionId}} - archive a question</li>
 * </ul>
 * <p>
 * The controller is thin: authorization, state transitions, validation and audit all
 * live in {@link QuestionService}. This controller only resolves the acting admin,
 * translates service exceptions into the API error contract, and returns DTO
 * projections (never JPA entities). Request bodies are validated with {@code @Valid}.
 * Answer keys are exposed only on admin projections; team projections
 * ({@link TeamQuestionView}) never include them.
 * All mutating endpoints require a valid CSRF token (login POSTs are the only
 * exempted routes in {@link com.mathverse.security.SecurityConfig}).
 */
@RestController
@RequestMapping("/api/v1/admin/questions")
@PreAuthorize("hasRole('ADMIN')")
public class QuestionController {

    private final QuestionService questionService;
    private final AdminUserRepository adminUserRepository;

    @Autowired
    public QuestionController(QuestionService questionService, AdminUserRepository adminUserRepository) {
        this.questionService = questionService;
        this.adminUserRepository = adminUserRepository;
    }

    /** List independent question master records; nothing is automatically assigned. */
    @GetMapping
    public List<AdminQuestionView> listQuestions(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(required = false) QuestionScope questionScope
    ) {
        AdminUser admin = resolveAdmin(principal);
        return questionService.listAdminQuestions(questionScope);
    }

    /**
     * Create a new DRAFT question. Returns 201 with the question view.
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public QuestionAdminView createQuestion(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody QuestionInput input
    ) {
        AdminUser admin = resolveAdmin(principal);
        return execute(() -> toView(questionService.createQuestion(input, admin)));
    }

    /**
     * Update a question only where its lifecycle permits changes. Rejected with 409
     * if already PUBLISHED or ARCHIVED. Request validation matches createQuestion.
     */
    @PutMapping("/{questionId}")
    public QuestionAdminView updateDraftQuestion(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID questionId,
            @Valid @RequestBody QuestionInput input
    ) {
        AdminUser admin = resolveAdmin(principal);
        return execute(() -> toView(questionService.updateDraftQuestion(questionId, input, admin)));
    }

    /**
     * PATCH uses the same required full {@link QuestionInput} body as PUT; it is
     * not partial-field patching. Rejected with 409 if PUBLISHED or ARCHIVED.
     */
    @PatchMapping("/{questionId}")
    public QuestionAdminView patchQuestion(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID questionId,
            @Valid @RequestBody QuestionInput input
    ) {
        AdminUser admin = resolveAdmin(principal);
        return execute(() -> toView(questionService.updateDraftQuestion(questionId, input, admin)));
    }

    /**
     * Mark a DRAFT question READY. Rejected with 409 if not DRAFT or options invalid.
     */
    @PostMapping("/{questionId}/ready")
    public QuestionAdminView markReady(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID questionId
    ) {
        AdminUser admin = resolveAdmin(principal);
        return execute(() -> toView(questionService.markReady(questionId, admin)));
    }

    /**
     * Mark a PUBLISHED Super Over question back to READY.
     * Allows admin to unbundle published questions so the five-question bank
     * can be rebalanced (1–2 PUBLISHED, remaining READY).
     */
    @PostMapping("/{questionId}/published-back-to-ready")
    public QuestionAdminView markPublishedBackToReady(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID questionId
    ) {
        AdminUser admin = resolveAdmin(principal);
        return execute(() -> toView(questionService.markPublishedBackToReady(questionId, admin)));
    }

    /**
     * Admin-only discovery of prepared READY SUPER_OVER questions for Super Over
     * selection. Returns fields needed to display and select questions (IDs,
     * content, options); correct answers are never exposed. Admin selects one or
     * two distinct question IDs; publication reuses {@link #publishSuperOverQuestions}.
     */
    @GetMapping("/super-over/prepared")
    public List<SuperOverPreparedQuestionView> getPreparedSuperOverQuestions(@AuthenticationPrincipal AuthPrincipal principal) {
        resolveAdmin(principal);
        return execute(() -> questionService.getPreparedSuperOverQuestions());
    }

    /** Publish the Admin-selected one or two questions from the five prepared Super Over questions. */
    @PostMapping("/publish-super-over")
    public List<QuestionAdminView> publishSuperOverQuestions(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestBody(required = false) SuperOverQuestionPublishRequest request
    ) {
        AdminUser admin = resolveAdmin(principal);
        if (request == null) {
            throw new InvalidRequestException("questionIds is required");
        }
        return execute(() ->
                questionService.publishSuperOverQuestions(request.questionIds(), admin).stream()
                        .map(this::toView)
                        .toList()
        );
    }

    /**
     * Archive a question. No-op-safe: returns 204 once archived.
     */
    @DeleteMapping("/{questionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archiveQuestion(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID questionId
    ) {
        AdminUser admin = resolveAdmin(principal);
        execute(() -> {
            questionService.archiveQuestion(questionId, admin);
            return null;
        });
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private AdminUser resolveAdmin(AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() != AuthPrincipal.Role.ADMIN) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        AdminUser admin = adminUserRepository.findById(principal.id())
                .orElseThrow(() -> new ForbiddenOperationException("Authorized active Admin is required"));
        if (admin.getStatus() != AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        return admin;
    }

    private QuestionAdminView toView(Question question) {
        return new QuestionAdminView(
                question.getId(),
                question.getRound() == null ? null : question.getRound().getId(),
                question.getQuestionScope(),
                question.getQuestionText(),
                question.getContentFormat(),
                question.getMediaUrl(),
                question.getMediaAltText(),
                question.getDifficulty(),
                question.getPoints(),
                question.getStatus(),
                question.getCreatedAt(),
                question.getUpdatedAt()
        );
    }

    /**
     * Re-throws explicit API failures; translates only unknown framework-style
     * validation/state exceptions into stable API failures. No internal exception
     * message, SQL detail, or stack information is echoed to callers. Known
     * conflicts and not-found responses keep their status/code. No business
     * logic is duplicated here.
     */
    private <T> T execute(QuestionAction<T> action) {
        try {
            return action.apply();
        } catch (InvalidRequestException | ResourceNotFoundException | ConflictException
                 | InvalidStateTransitionException | ForbiddenOperationException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            // Compatibility for untyped validation/not-found failures; never echo
            // exception text. Explicit ResourceNotFoundException above is preferred.
            String message = e.getMessage();
            if (message != null && message.contains("not found")) {
                throw new ResourceNotFoundException("Resource not found");
            }
            throw new InvalidRequestException("Invalid request");
        } catch (IllegalStateException e) {
            throw new InvalidStateTransitionException("Invalid state transition");
        }
    }

    @FunctionalInterface
    private interface QuestionAction<T> {
        T apply();
    }
}
