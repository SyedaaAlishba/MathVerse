package com.mathverse.team;

import com.mathverse.auth.AuthPrincipal;
import com.mathverse.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Controller + security tests for team-facing dashboard / state / results /
 * current-competition discovery. Team identity comes only from the
 * authenticated principal; ACTIVE-team + correct-competition + eligibility
 * enforcement lives in {@link TeamDashboardService}; no answer keys or other
 * teams' private data.
 */
@WebMvcTest(controllers = TeamDashboardController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class TeamDashboardControllerTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;


    @Autowired private MockMvc mockMvc;

    @MockitoBean private TeamDashboardService teamDashboardService;

    // ------------------------------------------------------------------ auth

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @org.junit.jupiter.api.BeforeEach
    void stubActiveTeamLookup() {
        org.mockito.Mockito.lenient().when(teamRepository.findById(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(inv -> {
                    java.util.UUID id = inv.getArgument(0);
                    com.mathverse.team.Team team = org.mockito.Mockito.mock(com.mathverse.team.Team.class);
                    org.mockito.Mockito.lenient().when(team.getId()).thenReturn(id);
                    org.mockito.Mockito.lenient().when(team.getStatus()).thenReturn(com.mathverse.team.TeamStatus.ACTIVE);
                    return java.util.Optional.of(team);
                });
    }

    @Test
    void dashboard_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/team/dashboard")).andExpect(status().isUnauthorized());
    }

    @Test
    void state_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/team/state")).andExpect(status().isUnauthorized());
    }

    @Test
    void results_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/team/results")).andExpect(status().isUnauthorized());
    }

    @Test
    void competition_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/team/competition")).andExpect(status().isUnauthorized());
    }

    @Test
    void state_adminRole_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/team/state")
                        .with(adminPrincipal())
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ GET /team/dashboard

    @Test
    void dashboard_team_returns200_teamIdFromPrincipalOnly() throws Exception {
        UUID teamId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();
        Instant serverTime = Instant.parse("2026-12-02T10:30:00Z");

        TeamStateView state = new TeamStateView(
                serverTime,
                "ACTIVE",
                new TeamStateView.TeamRoundView(
                        UUID.randomUUID(),
                        1, "Mind Maze", "ACTIVE",
                        Instant.parse("2026-12-02T10:45:00Z"), 900),
                new TeamStateView.TeamParticipationView("ELIGIBLE"),
                false);

        when(teamDashboardService.getDashboard(teamId)).thenReturn(new TeamDashboardView(
                new TeamDashboardView.TeamIdentityView(teamId, "Team Alpha", "TEAM-001"),
                new TeamDashboardView.CompetitionView(competitionId, "MathVerse Cup", "ACTIVE", false),
                state,
                List.of(new TeamRoundResultView(
                        UUID.randomUUID(), 1, "RESULTS_PUBLISHED", 950, 950,
                        new TeamRoundResultView.TeamQualificationView("QUALIFIED", 810))),
                950,
                new TeamRoundResultView.TeamQualificationView("QUALIFIED", 810),
                List.of(new com.mathverse.leaderboard.LeaderboardEntry(teamId, "Team Alpha", 950, 1))));

        mockMvc.perform(get("/api/v1/team/dashboard")
                        .param("teamId", UUID.randomUUID().toString()) // client value must not matter
                        .with(teamPrincipal(teamId))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.team.teamId").value(teamId.toString()))
                .andExpect(jsonPath("$.team.teamName").value("Team Alpha"))
                .andExpect(jsonPath("$.competition.competitionId").value(competitionId.toString()))
                .andExpect(jsonPath("$.state.serverTime").value("2026-12-02T10:30:00Z"))
                .andExpect(jsonPath("$.results[0].totalPoints").value(950))
                .andExpect(jsonPath("$.cumulativePoints").value(950))
                .andExpect(jsonPath("$.qualification.status").value("QUALIFIED"))
                .andExpect(jsonPath("$.leaderboard[0].rank").value(1))
                // never answer keys / per-question correctness / other teams' private data
                .andExpect(jsonPath("$.isCorrect").doesNotExist())
                .andExpect(jsonPath("$.answerKey").doesNotExist())
                .andExpect(jsonPath("$.correctOptionId").doesNotExist())
                .andExpect(jsonPath("$.pointsAwarded").doesNotExist());

        verify(teamDashboardService).getDashboard(teamId);
    }

    // ------------------------------------------------------------------ GET /team/state

    @Test
    void state_team_returnsApiV12ContractShape() throws Exception {
        UUID teamId = UUID.randomUUID();
        Instant serverTime = Instant.parse("2026-12-02T10:30:00Z");
        Instant deadlineAt = Instant.parse("2026-12-02T10:45:00Z");

        when(teamDashboardService.getState(teamId)).thenReturn(new TeamStateView(
                serverTime,
                "ACTIVE",
                new TeamStateView.TeamRoundView(UUID.randomUUID(), 1, "Mind Maze", "ACTIVE", deadlineAt, 900),
                new TeamStateView.TeamParticipationView("ELIGIBLE"),
                false));

        mockMvc.perform(get("/api/v1/team/state")
                        .param("teamId", UUID.randomUUID().toString())
                        .with(teamPrincipal(teamId))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serverTime").value("2026-12-02T10:30:00Z"))
                .andExpect(jsonPath("$.competitionStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.round.roundNumber").value(1))
                .andExpect(jsonPath("$.round.roundId").isString())
                .andExpect(jsonPath("$.round.name").value("Mind Maze"))
                .andExpect(jsonPath("$.round.status").value("ACTIVE"))
                .andExpect(jsonPath("$.round.deadlineAt").value("2026-12-02T10:45:00Z"))
                .andExpect(jsonPath("$.round.remainingSeconds").value(900))
                .andExpect(jsonPath("$.participation.status").value("ELIGIBLE"))
                .andExpect(jsonPath("$.paused").value(false))
                .andExpect(jsonPath("$.isCorrect").doesNotExist())
                .andExpect(jsonPath("$.answerKey").doesNotExist());

        verify(teamDashboardService).getState(teamId);
    }

    // ------------------------------------------------------------------ GET /team/results

    @Test
    void results_team_returnsPublishedResultsCumulativePointsQualificationOnly() throws Exception {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();

        when(teamDashboardService.getResults(teamId)).thenReturn(List.of(new TeamRoundResultView(
                roundId, 1, "RESULTS_PUBLISHED", 950, 950,
                new TeamRoundResultView.TeamQualificationView("QUALIFIED", 810))));

        mockMvc.perform(get("/api/v1/team/results")
                        .with(teamPrincipal(teamId))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].roundId").value(roundId.toString()))
                .andExpect(jsonPath("$[0].roundNumber").value(1))
                .andExpect(jsonPath("$[0].status").value("RESULTS_PUBLISHED"))
                .andExpect(jsonPath("$[0].totalPoints").value(950))
                .andExpect(jsonPath("$[0].cumulativePoints").value(950))
                .andExpect(jsonPath("$[0].qualification.status").value("QUALIFIED"))
                .andExpect(jsonPath("$[0].qualification.threshold").value(810))
                .andExpect(jsonPath("$[0].isCorrect").doesNotExist())
                .andExpect(jsonPath("$[0].answerKey").doesNotExist())
                .andExpect(jsonPath("$[0].submissions").doesNotExist());

        verify(teamDashboardService).getResults(teamId);
    }

    // ------------------------------------------------------------------ current competition discovery

    @Test
    void competition_team_returnsCurrentCompetition() throws Exception {
        UUID teamId = UUID.randomUUID();
        UUID competitionId = UUID.randomUUID();

        when(teamDashboardService.getCurrentCompetition(teamId)).thenReturn(new CurrentCompetitionView(
                competitionId, "MathVerse Cup", "ACTIVE", false));

        mockMvc.perform(get("/api/v1/team/competition")
                        .with(teamPrincipal(teamId))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(competitionId.toString()))
                .andExpect(jsonPath("$.name").value("MathVerse Cup"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.paused").value(false));

        verify(teamDashboardService).getCurrentCompetition(teamId);
    }

    // ------------------------------------------------------------------ fixtures

    private static RequestPostProcessor teamPrincipal(UUID id) {
        AuthPrincipal principal = new AuthPrincipal(id, "TEAM-001", "Team Alpha", AuthPrincipal.Role.TEAM);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }

    private static RequestPostProcessor adminPrincipal() {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), "admin", "Admin", AuthPrincipal.Role.ADMIN);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }
}
