package com.mathverse.superover;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.question.TeamQuestionView;
import com.mathverse.submission.SubmissionResponse;
import com.mathverse.submission.SubmissionResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

/**
 * Super Over endpoints (API Specification §14). Thin controller; all authorization,
 * eligibility, transition, scoring-isolation, append-only, audit, locking and winner
 * rules live in {@link SuperOverService}. No answer keys, secrets, or JPA entities are
 * exposed. No invented endpoints.
 */
@RestController
@RequestMapping("/api/v1")
public class SuperOverController {

    private final SuperOverService superOverService;
    private final AdminUserRepository adminUserRepository;

    public SuperOverController(SuperOverService superOverService, AdminUserRepository adminUserRepository) {
        this.superOverService = superOverService;
        this.adminUserRepository = adminUserRepository;
    }

    // ------------------------------- Admin -------------------------------

    /** API §14.1/14.2 Super Over eligibility preview (Round 4 tie + correct-answer comparison). */
    @GetMapping("/admin/super-over/eligibility")
    @PreAuthorize("hasRole('ADMIN')")
    public SuperOverEligibilityView getSuperOverEligibility(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam UUID competitionId
    ) {
        AdminUser admin = resolveAdmin(principal);
        return superOverService.getSuperOverEligibility(competitionId, admin);
    }

    /** API §14.2 {@code POST /admin/super-over}. */
    @PostMapping("/admin/super-over")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public SuperOverAdminView createSuperOver(
            @AuthenticationPrincipal AuthPrincipal principal,
            @jakarta.validation.Valid @RequestBody SuperOverCreationRequest request
    ) {
        AdminUser admin = resolveAdmin(principal);
        TieBreak created = superOverService.createSuperOver(request, admin);
        return superOverService.getAdminView(created.getId());
    }

    /** API §14.2 {@code POST /admin/super-over/{tieBreakId}/start-question}. */
    @PostMapping("/admin/super-over/{tieBreakId}/start-question")
    @PreAuthorize("hasRole('ADMIN')")
    public SuperOverAdminView startQuestion(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID tieBreakId
    ) {
        AdminUser admin = resolveAdmin(principal);
        TieBreak started = superOverService.startQuestion(tieBreakId, admin);
        return superOverService.getAdminView(started.getId());
    }

    /** Independent Super Over pause; does not pause Rounds 1–4 or competition-wide pause. */
    @PostMapping("/admin/super-over/{tieBreakId}/pause")
    @PreAuthorize("hasRole('ADMIN')")
    public SuperOverAdminView pauseSuperOver(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID tieBreakId
    ) {
        AdminUser admin = resolveAdmin(principal);
        TieBreak paused = superOverService.pauseSuperOver(tieBreakId, admin);
        return superOverService.getAdminView(paused.getId());
    }

    /** Independent Super Over resume; restores the preserved shared timer only. */
    @PostMapping("/admin/super-over/{tieBreakId}/resume")
    @PreAuthorize("hasRole('ADMIN')")
    public SuperOverAdminView resumeSuperOver(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID tieBreakId
    ) {
        AdminUser admin = resolveAdmin(principal);
        TieBreak resumed = superOverService.resumeSuperOver(tieBreakId, admin);
        return superOverService.getAdminView(resumed.getId());
    }

    /**
     * Classify a legacy PAUSED Super Over whose {@code pause_cause} is NULL.
     * The Admin chooses INDEPENDENT or GLOBAL; no written reason is required.
     * INDEPENDENT stays PAUSED for the normal resume action. GLOBAL stays PAUSED
     * while the competition is still globally paused, and auto-resumes atomically
     * if the competition was already globally resumed.
     */
    @PostMapping("/admin/super-over/{tieBreakId}/recover-pause-cause")
    @PreAuthorize("hasRole('ADMIN')")
    public SuperOverAdminView recoverLegacyPauseCause(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID tieBreakId,
            @Valid @RequestBody SuperOverPauseCauseRecoveryRequest request
    ) {
        AdminUser admin = resolveAdmin(principal);
        if (request == null || request.pauseCause() == null) {
            throw new InvalidRequestException("pauseCause is required");
        }
        TieBreak recovered = superOverService.recoverLegacyPauseCause(tieBreakId, admin, request.pauseCause());
        return superOverService.getAdminView(recovered.getId());
    }

    /** API §14.2 {@code GET /admin/super-over/{tieBreakId}}. */
    @GetMapping("/admin/super-over/{tieBreakId}")
    @PreAuthorize("hasRole('ADMIN')")
    public SuperOverAdminView getAdminSuperOver(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID tieBreakId
    ) {
        resolveAdmin(principal);
        return superOverService.getAdminView(tieBreakId);
    }

    /** API §14.4 {@code POST /admin/super-over/{tieBreakId}/resolve}. */
    @PostMapping("/admin/super-over/{tieBreakId}/resolve")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.OK)
    public SuperOverAdminView resolveSuperOver(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID tieBreakId,
            @RequestBody(required = false) SuperOverResolutionRequest request
    ) {
        AdminUser admin = resolveAdmin(principal);
        String resolutionNote = request == null ? null : request.resolutionNote();
        UUID winnerTeamId = request == null ? null : request.winnerTeamId();
        TieBreak resolved = superOverService.resolveSuperOver(tieBreakId, admin, resolutionNote, winnerTeamId);
        return superOverService.getAdminView(resolved.getId());
    }

    // ------------------------------- Team --------------------------------

    /** API §14.3 {@code GET /team/super-over}. */
    @GetMapping("/team/super-over")
    @PreAuthorize("hasRole('ROLE_TEAM')")
    public SuperOverTeamView getTeamSuperOver(@AuthenticationPrincipal AuthPrincipal principal) {
        return superOverService.getTeamView(teamId(principal));
    }

    /** API §14.3 {@code GET /team/super-over/accepted-answers}. */
    @GetMapping("/team/super-over/accepted-answers")
    @PreAuthorize("hasRole('ROLE_TEAM')")
    public Map<UUID, Boolean> getAcceptedAnswers(@AuthenticationPrincipal AuthPrincipal principal) {
        UUID teamId = teamId(principal);
        return superOverService.getAcceptedAnswersForTeam(teamId);
    }

    /** API §14.3 {@code GET /team/super-over/selected-options}. */
    @GetMapping("/team/super-over/selected-options")
    @PreAuthorize("hasRole('ROLE_TEAM')")
    public Map<UUID, UUID> getSelectedOptions(@AuthenticationPrincipal AuthPrincipal principal) {
        UUID teamId = teamId(principal);
        return superOverService.getSelectedOptionIdsForTeam(teamId);
    }

    /** API §14.3 {@code GET /team/super-over/questions/current}. */
    @GetMapping("/team/super-over/questions/current")
    @PreAuthorize("hasRole('ROLE_TEAM')")
    public java.util.List<TeamQuestionView> getCurrentQuestion(@AuthenticationPrincipal AuthPrincipal principal) {
        return superOverService.getCurrentQuestionForTeam(teamId(principal));
    }

    /** API §14.3 {@code POST /team/super-over/questions/{tieBreakQuestionId}/submissions}. */
    @PostMapping("/team/super-over/questions/{tieBreakQuestionId}/submissions")
    @PreAuthorize("hasRole('ROLE_TEAM')")
    @ResponseStatus(HttpStatus.CREATED)
    public SubmissionResponse submitSuperOverAnswer(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID tieBreakQuestionId,
            @Valid @RequestBody SuperOverSubmissionRequest request
    ) {
        UUID teamId = teamId(principal);
        if (request == null) {
            throw new InvalidRequestException("selectedOptionId is required");
        }
        UUID selectedOptionId = request.selectedOptionId();
        SubmissionResult result = superOverService.acceptSuperOverAnswer(
                teamId, tieBreakQuestionId, selectedOptionId);
        return new SubmissionResponse(
                "ACCEPTED",
                result.submissionId(),
                result.questionId(),
                result.acceptedAt(),
                result.alreadyAccepted()
        );
    }

    // ------------------------------ helpers ------------------------------

    private AdminUser resolveAdmin(AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() != AuthPrincipal.Role.ADMIN) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        AdminUser admin = adminUserRepository.findById(principal.id())
                .orElseThrow(() -> new ForbiddenOperationException("Authorized active Admin is required"));
        if (admin.getStatus() != com.mathverse.admin.AdminUserStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authorized active Admin is required");
        }
        return admin;
    }

    private static UUID teamId(AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() != AuthPrincipal.Role.TEAM) {
            throw new ForbiddenOperationException("Authenticated team is required");
        }
        return principal.id();
    }
}
