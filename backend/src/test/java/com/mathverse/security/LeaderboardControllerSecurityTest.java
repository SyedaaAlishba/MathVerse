package com.mathverse.security;

import com.mathverse.auth.AuthPrincipal;
import com.mathverse.leaderboard.LeaderboardEntry;
import com.mathverse.leaderboard.LeaderboardService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Security tests for {@code GET /api/v1/team/leaderboard}.
 * <p>
 * Covers unauthenticated access (401), TEAM-role success (200 with public
 * leaderboard data) and ADMIN-role denial (403) — the leaderboard is a
 * team-scoped endpoint, consistent with the existing deny-by-default /
 * role-separation conventions.
 */
@WebMvcTest(controllers = com.mathverse.leaderboard.LeaderboardController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(com.mathverse.security.SecurityConfig.class)
@ActiveProfiles("test")
class LeaderboardControllerSecurityTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;


    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LeaderboardService leaderboardService;

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @org.junit.jupiter.api.BeforeEach
    void stubActiveTeamLookup() {
        org.mockito.Mockito.when(teamRepository.findById(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(inv -> {
                    java.util.UUID id = inv.getArgument(0);
                    com.mathverse.team.Team team = org.mockito.Mockito.mock(com.mathverse.team.Team.class);
                    org.mockito.Mockito.when(team.getId()).thenReturn(id);
                    org.mockito.Mockito.when(team.getStatus()).thenReturn(com.mathverse.team.TeamStatus.ACTIVE);
                    return java.util.Optional.of(team);
                });
    }

    @Test
    void leaderboard_unauthenticated_returns401() throws Exception {
        // Authentication is rejected before request-parameter binding, so the
        // competitionId param does not change the expected 401.
        UUID competitionId = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/team/leaderboard")
                        .param("competitionId", competitionId.toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void leaderboard_team_returns200AndPublicData() throws Exception {
        UUID competitionId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        UUID authenticatedTeamId = UUID.randomUUID();
        when(leaderboardService.getLeaderboardForTeam(authenticatedTeamId, competitionId))
                .thenReturn(List.of(new LeaderboardEntry(teamId, "Alpha Team", 1000, 1)));

        mockMvc.perform(get("/api/v1/team/leaderboard")
                        .param("competitionId", competitionId.toString())
                        .with(teamPrincipal(authenticatedTeamId, "team-user", "Team User"))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$[0].teamId").value(teamId.toString()))
                .andExpect(jsonPath("$[0].teamName").value("Alpha Team"))
                .andExpect(jsonPath("$[0].cumulativePoints").value(1000))
                .andExpect(jsonPath("$[0].rank").value(1))
                // No answer keys or private per-team data in leaderboard entries.
                .andExpect(jsonPath("$[0].isCorrect").doesNotExist())
                .andExpect(jsonPath("$[0].answerKey").doesNotExist())
                .andExpect(jsonPath("$[0].submissions").doesNotExist());
    }

    @Test
    void leaderboard_team_withoutCompetitionId_discoversCurrentCompetition() throws Exception {
        UUID authenticatedTeamId = UUID.randomUUID();
        when(leaderboardService.getLeaderboardForTeam(authenticatedTeamId, null))
                .thenReturn(List.of(new LeaderboardEntry(UUID.randomUUID(), "Alpha Team", 500, 1)));

        mockMvc.perform(get("/api/v1/team/leaderboard")
                        .with(teamPrincipal(authenticatedTeamId, "team-user", "Team User"))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].cumulativePoints").value(500));
    }

    @Test
    void leaderboard_admin_returns403() throws Exception {
        UUID competitionId = UUID.randomUUID();
        // Team-scoped endpoint: admin is forbidden, following existing role
        // separation. The competitionId param is present so method security
        // (@PreAuthorize ROLE_TEAM) is reached rather than failing parameter binding.
        mockMvc.perform(get("/api/v1/team/leaderboard")
                        .param("competitionId", competitionId.toString())
                        .with(adminPrincipal("admin-user", "Event Admin"))
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ fixtures

    private static RequestPostProcessor teamPrincipal(
            String loginId, String displayName) {
        return teamPrincipal(UUID.randomUUID(), loginId, displayName);
    }

    private static RequestPostProcessor teamPrincipal(
            UUID id, String loginId, String displayName) {
        AuthPrincipal principal = new AuthPrincipal(id, loginId, displayName, AuthPrincipal.Role.TEAM);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }

    private static RequestPostProcessor adminPrincipal(
            String loginId, String displayName) {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), loginId, displayName, AuthPrincipal.Role.ADMIN);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }
}
