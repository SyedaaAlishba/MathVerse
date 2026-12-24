package com.mathverse.team;

import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Team-facing dashboard, competition state, published results, and current
 * competition discovery (API Specification v1.2 §6.3 / §10.1).
 * <p>
 * Team identity is derived only from the authenticated principal — never from
 * client-supplied data. Only ACTIVE teams in the correct competition may read;
 * nothing exposes answer keys, per-question correctness/points, internal
 * scoring/verification metadata, or other teams' private data.
 */
@RestController
@RequestMapping("/api/v1/team")
@PreAuthorize("hasRole('ROLE_TEAM')")
public class TeamDashboardController {

    private final TeamDashboardService teamDashboardService;

    public TeamDashboardController(TeamDashboardService teamDashboardService) {
        this.teamDashboardService = teamDashboardService;
    }

    /** GET /api/v1/team/dashboard — authenticated team's permitted dashboard. */
    @GetMapping("/dashboard")
    public TeamDashboardView getDashboard(@AuthenticationPrincipal AuthPrincipal principal) {
        return teamDashboardService.getDashboard(teamId(principal));
    }

    /**
     * GET /api/v1/team/state — current round, server time, shared deadline,
     * remaining seconds, current applicable round ID, team participation, global paused status.
     */
    @GetMapping("/state")
    public TeamStateView getState(@AuthenticationPrincipal AuthPrincipal principal) {
        return teamDashboardService.getState(teamId(principal));
    }

    /**
     * GET /api/v1/team/results — only this team's permitted published results;
     * cumulative points; qualification status (QUALIFIED / ELIMINATED /
     * NOT_APPLICABLE). Unpublished results and qualification are not exposed.
     */
    @GetMapping("/results")
    public List<TeamRoundResultView> getResults(@AuthenticationPrincipal AuthPrincipal principal) {
        return teamDashboardService.getResults(teamId(principal));
    }

    /**
     * GET /api/v1/team/competition — current-competition discovery so teams can
     * reach the leaderboard (and other team APIs) without manually supplying
     * {@code competitionId}.
     */
    @GetMapping("/competition")
    public CurrentCompetitionView getCurrentCompetition(@AuthenticationPrincipal AuthPrincipal principal) {
        return teamDashboardService.getCurrentCompetition(teamId(principal));
    }

    private static UUID teamId(AuthPrincipal principal) {
        if (principal == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() != AuthPrincipal.Role.TEAM) {
            throw new ForbiddenOperationException("Team role required");
        }
        if (principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        return principal.id();
    }
}
