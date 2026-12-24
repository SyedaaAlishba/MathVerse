package com.mathverse.leaderboard;

import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ForbiddenOperationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Team-facing competition leaderboard endpoint.
 * <p>
 * Endpoint (API contract §9):
 * <ul>
 *   <li>GET {@code /api/v1/team/leaderboard} — the public cumulative leaderboard.</li>
 * </ul>
 * Only authenticated teams may access it ({@code hasRole('ROLE_TEAM')}). Admin
 * access follows the existing deny-by-default / role-separation conventions: this
 * is a team-scoped endpoint, so an admin calling it is forbidden (403) just like
 * any other team-only endpoint.
 * <p>
 * The controller is thin; all ranking logic lives in {@link LeaderboardService}
 * and is computed from persisted score data only.
 */
@RestController
@RequestMapping("/api/v1/team")
@PreAuthorize("hasRole('ROLE_TEAM')")
public class LeaderboardController {

    private final LeaderboardService leaderboardService;

    @Autowired
    public LeaderboardController(LeaderboardService leaderboardService) {
        this.leaderboardService = leaderboardService;
    }

    /**
     * GET: Retrieve the competition leaderboard.
     * <p>
     * Returns the active teams of the competition ranked by cumulative points
     * descending. Equal points receive equal rank (competition ranking:
     * 1, 2, 2, 4). Active-round scores are included as provisional; Super Over
     * points are excluded. Teams from unrelated competitions are never returned.
     * <p>
     * Team identity comes from the authenticated principal; only ACTIVE teams
     * in the correct competition may read. {@code competitionId} is
     * <b>optional</b>: when omitted, the team's current competition is
     * discovered automatically; when supplied it must match the team's
     * competition. Current-competition discovery is also available at
     * {@code GET /api/v1/team/competition}.
     *
     * @param principal authenticated team
     * @param competitionId optional competition; {@code null} = current competition
     */
    @GetMapping("/leaderboard")
    public List<LeaderboardEntry> getLeaderboard(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(required = false) UUID competitionId
    ) {
        return leaderboardService.getLeaderboardForTeam(teamId(principal), competitionId);
    }

    private static UUID teamId(AuthPrincipal principal) {
        if (principal == null || principal.id() == null) {
            throw new AuthenticationRequiredException("Authentication required");
        }
        if (principal.role() != AuthPrincipal.Role.TEAM) {
            throw new ForbiddenOperationException("Team role required");
        }
        return principal.id();
    }
}
