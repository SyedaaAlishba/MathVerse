package com.mathverse.submission;

import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.question.QuestionService;
import com.mathverse.question.TeamQuestionView;
import com.mathverse.round.RoundRepository;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * Team-facing question retrieval and answer submission endpoints scoped to a round.
 * <p>
 * Endpoints (API contract):
 * <ul>
 *   <li>GET {@code /api/v1/team/rounds/{roundId}/questions} — published questions for a round.</li>
 *   <li>GET {@code /api/v1/team/rounds/{roundId}/submissions} — this team's accepted answer states.</li>
 *   <li>POST {@code /api/v1/team/rounds/{roundId}/questions/{questionId}/submissions} — submit an answer.</li>
 * </ul>
 * All validity decisions (team ownership, active round, global pause, deadline,
 * option ownership, PUBLISHED status, duplicate/idempotency prevention, correctness
 * and points) are enforced server-side in {@link SubmissionService}; this controller
 * is thin and never exposes answer keys or per-question points to the team.
 */
@RestController
@RequestMapping("/api/v1/team/rounds")
@PreAuthorize("hasRole('ROLE_TEAM')")
public class SubmissionController {

    private final SubmissionService submissionService;
    private final QuestionService questionService;
    private final RoundRepository roundRepository;
    private final TeamRepository teamRepository;

    @Autowired
    public SubmissionController(SubmissionService submissionService, QuestionService questionService,
                                RoundRepository roundRepository, TeamRepository teamRepository) {
        this.submissionService = submissionService;
        this.questionService = questionService;
        this.roundRepository = roundRepository;
        this.teamRepository = teamRepository;
    }

    /**
     * GET: Retrieve published questions for a round (team-facing).
     * <p>
     * Returns the PUBLISHED questions for the given round as team-safe projections.
     * Answer-key fields (e.g. isCorrect) are intentionally omitted.
     * HTTP 404 if the round is not found.
     */
    @GetMapping("/{roundId}/questions")
    public List<TeamQuestionView> getPublishedQuestionsForRound(
            @PathVariable UUID roundId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        UUID teamId = requireActiveTeam(principal);
        return submissionService.getPublishedQuestionsForRound(roundId, teamId);
    }

    /** Return only this authenticated team's accepted selections for the eligible round. */
    @GetMapping("/{roundId}/submissions")
    public List<TeamAcceptedSubmissionView> getAcceptedSubmissionsForRound(
            @PathVariable UUID roundId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        UUID teamId = requireActiveTeam(principal);
        return submissionService.getAcceptedSubmissionsForRound(roundId, teamId);
    }

    /**
     * POST: Submit an answer to a specific question within a round.
     * <p>
     * The request contains only the selected option id.
     * The browser never supplies team, correctness, points, or timestamps.
     * Server determines correctness, awards points, and enforces all constraints.
     * <p>
     * Validation, not-found, invalid-state and conflict failures are rendered as
     * {@code ApiError} by the shared exception handler.
     */
    @PostMapping("/{roundId}/questions/{questionId}/submissions")
    @ResponseStatus(HttpStatus.CREATED)
    public SubmissionResponse submitWithRoundContext(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable UUID roundId,
            @PathVariable UUID questionId,
            @Valid @RequestBody SubmissionRequest request
    ) {
        UUID teamId = requireActiveTeam(principal);

        if (request == null || request.selectedOptionId() == null) {
            throw new InvalidRequestException("selectedOptionId is required");
        }

        SubmissionResult result = submissionService.acceptSubmission(
                teamId,
                roundId,
                questionId,
                request.selectedOptionId()
        );
        return new SubmissionResponse(
                "ACCEPTED",
                result.submissionId(),
                result.questionId(),
                result.acceptedAt(),
                result.alreadyAccepted()
        );
    }

    private UUID requireActiveTeam(AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() != AuthPrincipal.Role.TEAM) {
            throw new ForbiddenOperationException("Authenticated active team is required");
        }
        Team team = teamRepository.findById(principal.id())
                .orElseThrow(() -> new ForbiddenOperationException("Authenticated active team is required"));
        if (team.getStatus() != TeamStatus.ACTIVE) {
            throw new ForbiddenOperationException("Authenticated active team is required");
        }
        return principal.id();
    }
}
