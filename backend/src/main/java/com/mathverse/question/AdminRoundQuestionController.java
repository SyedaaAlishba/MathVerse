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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Admin question-management API scoped to a round (API Specification v1.2, section 7.4).
 * <ul>
 *   <li>{@code GET /api/v1/admin/rounds/{roundId}/questions} - admin questions, options,
 *       and correct-answer keys. Answer keys are admin-only; no team projection
 *       (e.g. {@link TeamQuestionView}) ever includes them.</li>
 *   <li>{@code POST /api/v1/admin/rounds/{roundId}/questions} - create a question in
 *       the round using the existing {@link QuestionService#createQuestion} logic.
 *       The round id from the path binds the question; a conflicting body round id is ignored.</li>
 *   <li>{@code POST /api/v1/admin/rounds/{roundId}/validate-questions} - checks nine
 *       questions; 3 Easy / 3 Medium / 3 Hard; four options per MCQ; exactly one correct
 *       option; valid content; valid relationships; valid round association. This checks
 *       application data only; it does not replace Super Over's independent two-admin
 *       answer-key verification.</li>
 * </ul>
 * Request bodies are validated with {@code @Valid}; malformed input returns 400.
 * All endpoints require an authorized active ADMIN; CSRF is required on POST.
 */
@RestController
@RequestMapping("/api/v1/admin/rounds")
@PreAuthorize("hasRole('ADMIN')")
public class AdminRoundQuestionController {

    private final QuestionService questionService;
    private final AdminUserRepository adminUserRepository;

    @Autowired
    public AdminRoundQuestionController(QuestionService questionService, AdminUserRepository adminUserRepository) {
        this.questionService = questionService;
        this.adminUserRepository = adminUserRepository;
    }

    /**
     * Retrieve administrative question data for a round, including options and
     * correct-answer keys. 404 if the round does not exist.
     */
    @GetMapping("/{roundId}/questions")
    public List<AdminQuestionView> listRoundQuestions(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID roundId
    ) {
        resolveAdmin(principal);
        return execute(() -> questionService.getAdminQuestionsForRound(roundId));
    }

    /**
     * Create a new DRAFT question in this round. Returns 201 with the admin view.
     */
    @PostMapping("/{roundId}/questions")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminQuestionView createRoundQuestion(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID roundId,
            @Valid @RequestBody QuestionInput input
    ) {
        AdminUser admin = resolveAdmin(principal);
        if (input == null) {
            throw new InvalidRequestException("QuestionInput must not be null");
        }
        QuestionInput effectiveInput = new QuestionInput(
                roundId,
                input.questionScope(),
                input.questionText(),
                input.contentFormat(),
                input.mediaUrl(),
                input.mediaAltText(),
                input.difficulty(),
                input.points(),
                input.options()
        );
        return execute(() -> {
            Question created = questionService.createQuestion(effectiveInput, admin);
            return questionService.getAdminQuestion(created.getId());
        });
    }

    /**
     * Validate round readiness: nine READY MAIN questions; 3 Easy / 3 Medium /
     * 3 Hard; four options per MCQ; exactly one correct option; valid content;
     * valid relationships; valid round association.
     */
    @PostMapping("/{roundId}/validate-questions")
    public QuestionValidationResult validateQuestions(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID roundId
    ) {
        resolveAdmin(principal);
        return execute(() -> questionService.validateRoundQuestions(roundId));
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

    private <T> T execute(AdminRoundQuestionAction<T> action) {
        try {
            return action.apply();
        } catch (InvalidRequestException | ResourceNotFoundException | ForbiddenOperationException
                 | ConflictException | InvalidStateTransitionException e) {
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
    private interface AdminRoundQuestionAction<T> {
        T apply();
    }
}
