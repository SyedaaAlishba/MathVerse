package com.mathverse.results;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Dedicated read-only Admin Results Dashboard API. Every endpoint requires an
 * authenticated ACTIVE Admin (role check plus database status), is scoped to
 * one competition/round/team, and never returns the full competition details
 * payload. Question-wise breakdown is additionally gated server-side by
 * {@link AdminResultsService} until the round is closed.
 */
@RestController
@RequestMapping("/api/v1/admin/results")
@PreAuthorize("hasRole('ADMIN')")
public class AdminResultsController {

    private final AdminResultsService adminResultsService;
    private final AdminUserRepository adminUserRepository;

    public AdminResultsController(
            AdminResultsService adminResultsService,
            AdminUserRepository adminUserRepository
    ) {
        this.adminResultsService = adminResultsService;
        this.adminUserRepository = adminUserRepository;
    }

    @GetMapping("/competitions/{competitionId}/overview")
    public AdminCompetitionResultsView getCompetitionOverview(
            @PathVariable UUID competitionId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        resolveAdmin(principal);
        return adminResultsService.getCompetitionOverview(competitionId);
    }

    @GetMapping("/competitions/{competitionId}/rounds/{roundId}")
    public AdminRoundResultsView getRoundResults(
            @PathVariable UUID competitionId,
            @PathVariable UUID roundId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        resolveAdmin(principal);
        return adminResultsService.getRoundResults(competitionId, roundId);
    }

    @GetMapping("/competitions/{competitionId}/rounds/{roundId}/teams/{teamId}")
    public AdminTeamRoundDetailView getTeamRoundDetail(
            @PathVariable UUID competitionId,
            @PathVariable UUID roundId,
            @PathVariable UUID teamId,
            @AuthenticationPrincipal AuthPrincipal principal
    ) {
        resolveAdmin(principal);
        return adminResultsService.getTeamRoundDetail(competitionId, roundId, teamId);
    }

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
}
