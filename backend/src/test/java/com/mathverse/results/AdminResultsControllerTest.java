package com.mathverse.results;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.competition.CompetitionStatus;
import com.mathverse.round.RoundStatus;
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

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminResultsController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class AdminResultsControllerTest {

    @Autowired MockMvc mockMvc;
    @MockitoBean AdminResultsService adminResultsService;
    @MockitoBean AdminUserRepository adminUserRepository;
    @MockitoBean com.mathverse.team.TeamRepository teamRepository;
    @MockitoBean com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @Test
    void activeAdminGetsScopedCompetitionOverviewWithSeparateSuperOver() throws Exception {
        AuthPrincipal principal = activeAdmin();
        UUID competitionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        UUID tieBreakId = UUID.randomUUID();
        when(adminResultsService.getCompetitionOverview(competitionId)).thenReturn(
                new AdminCompetitionResultsView(
                        competitionId,
                        "MathVerse 2026",
                        CompetitionStatus.ACTIVE,
                        false,
                        List.of(new AdminCompetitionResultsView.RoundSummary(
                                roundId,
                                1,
                                "Mind Maze",
                                RoundStatus.RESULTS_PUBLISHED,
                                Instant.parse("2026-12-09T09:30:00Z"),
                                Instant.parse("2026-12-09T09:31:00Z"),
                                Instant.parse("2026-12-09T09:32:00Z"),
                                true
                        )),
                        List.of(new AdminCompetitionResultsView.Standing(
                                teamId, "Team Alpha", 2430, 1, "QUALIFIED", 2430)),
                        List.of(new AdminCompetitionResultsView.SuperOverResult(
                                tieBreakId,
                                "COMPLETED",
                                teamId,
                                "Team Alpha",
                                2,
                                5,
                                Instant.parse("2026-12-09T11:00:00Z"),
                                Instant.parse("2026-12-09T11:05:00Z"),
                                Instant.parse("2026-12-09T11:05:00Z"),
                                "Winner by correct answers"
                        ))
                )
        );

        mockMvc.perform(get("/api/v1/admin/results/competitions/{competitionId}/overview", competitionId)
                        .with(authentication(authToken(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(competitionId.toString()))
                .andExpect(jsonPath("$.competitionName").value("MathVerse 2026"))
                .andExpect(jsonPath("$.rounds[0].roundId").value(roundId.toString()))
                .andExpect(jsonPath("$.rounds[0].questionsUnlocked").value(true))
                .andExpect(jsonPath("$.standings[0].teamId").value(teamId.toString()))
                .andExpect(jsonPath("$.standings[0].cumulativePoints").value(2430))
                .andExpect(jsonPath("$.standings[0].overallRank").value(1))
                .andExpect(jsonPath("$.standings[0].qualificationStatus").value("QUALIFIED"))
                .andExpect(jsonPath("$.standings[0].qualificationThreshold").value(2430))
                .andExpect(jsonPath("$.superOver[0].tieBreakId").value(tieBreakId.toString()))
                .andExpect(jsonPath("$.superOver[0].winnerTeamName").value("Team Alpha"))
                .andExpect(jsonPath("$.superOver[0].questionCount").value(5));
        verify(adminResultsService).getCompetitionOverview(competitionId);
    }

    @Test
    void activeAdminGetsRoundTeamScoresWithRanksAndCumulativeStanding() throws Exception {
        AuthPrincipal principal = activeAdmin();
        UUID competitionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        when(adminResultsService.getRoundResults(competitionId, roundId)).thenReturn(
                new AdminRoundResultsView(
                        competitionId,
                        roundId,
                        1,
                        "Mind Maze",
                        RoundStatus.RESULTS_PUBLISHED,
                        Instant.parse("2026-12-09T09:30:00Z"),
                        Instant.parse("2026-12-09T09:31:00Z"),
                        Instant.parse("2026-12-09T09:32:00Z"),
                        true,
                        List.of(new AdminRoundResultsView.TeamScore(
                                teamId,
                                "Team Alpha",
                                300,
                                3,
                                4,
                                1,
                                700,
                                2,
                                "QUALIFIED",
                                810
                        ))
                )
        );

        mockMvc.perform(get("/api/v1/admin/results/competitions/{competitionId}/rounds/{roundId}",
                        competitionId, roundId)
                        .with(authentication(authToken(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(competitionId.toString()))
                .andExpect(jsonPath("$.roundId").value(roundId.toString()))
                .andExpect(jsonPath("$.questionsUnlocked").value(true))
                .andExpect(jsonPath("$.teams[0].teamName").value("Team Alpha"))
                .andExpect(jsonPath("$.teams[0].roundPoints").value(300))
                .andExpect(jsonPath("$.teams[0].correctAnswers").value(3))
                .andExpect(jsonPath("$.teams[0].submittedAnswers").value(4))
                .andExpect(jsonPath("$.teams[0].roundRank").value(1))
                .andExpect(jsonPath("$.teams[0].cumulativePoints").value(700))
                .andExpect(jsonPath("$.teams[0].overallRank").value(2))
                .andExpect(jsonPath("$.teams[0].qualificationStatus").value("QUALIFIED"));
    }

    @Test
    void activeAdminGetsClosedRoundQuestionWiseTeamDetail() throws Exception {
        AuthPrincipal principal = activeAdmin();
        UUID competitionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID correctOptionId = UUID.randomUUID();
        when(adminResultsService.getTeamRoundDetail(competitionId, roundId, teamId)).thenReturn(
                new AdminTeamRoundDetailView(
                        competitionId,
                        roundId,
                        1,
                        "Mind Maze",
                        RoundStatus.RESULTS_PUBLISHED,
                        teamId,
                        "Team Alpha",
                        100,
                        1,
                        1,
                        1,
                        List.of(new AdminTeamRoundDetailView.QuestionResult(
                                questionId,
                                "What is 2 + 2?",
                                "EASY",
                                "PLAIN_TEXT",
                                null,
                                null,
                                100,
                                new AdminTeamRoundDetailView.OptionView(
                                        UUID.randomUUID(), "B", "5", "PLAIN_TEXT", null, null),
                                new AdminTeamRoundDetailView.OptionView(
                                        correctOptionId, "C", "4", "PLAIN_TEXT", null, null),
                                "INCORRECT",
                                0,
                                Instant.parse("2026-12-09T09:10:00Z")
                        ))
                )
        );

        mockMvc.perform(get("/api/v1/admin/results/competitions/{competitionId}/rounds/{roundId}/teams/{teamId}",
                        competitionId, roundId, teamId)
                        .with(authentication(authToken(principal))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(teamId.toString()))
                .andExpect(jsonPath("$.roundStatus").value("RESULTS_PUBLISHED"))
                .andExpect(jsonPath("$.questions[0].questionText").value("What is 2 + 2?"))
                .andExpect(jsonPath("$.questions[0].difficulty").value("EASY"))
                .andExpect(jsonPath("$.questions[0].selectedOption.optionLabel").value("B"))
                .andExpect(jsonPath("$.questions[0].correctOption.optionLabel").value("C"))
                .andExpect(jsonPath("$.questions[0].status").value("INCORRECT"))
                .andExpect(jsonPath("$.questions[0].pointsEarned").value(0))
                .andExpect(jsonPath("$.questions[0].submittedAt").value("2026-12-09T09:10:00Z"));
    }

    @Test
    void teamDetailBeforeRoundCloseIsRejectedByBackendWithConflict() throws Exception {
        AuthPrincipal principal = activeAdmin();
        UUID competitionId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID teamId = UUID.randomUUID();
        when(adminResultsService.getTeamRoundDetail(competitionId, roundId, teamId))
                .thenThrow(new InvalidStateTransitionException(
                        "Question-wise breakdown and correct answers are unavailable until the round is closed"));

        mockMvc.perform(get("/api/v1/admin/results/competitions/{competitionId}/rounds/{roundId}/teams/{teamId}",
                        competitionId, roundId, teamId)
                        .with(authentication(authToken(principal))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"))
                .andExpect(jsonPath("$.message").value("The requested state transition is not allowed"))
                .andExpect(jsonPath("$.details[0].field").value("reason"))
                .andExpect(jsonPath("$.details[0].message")
                        .value("Question-wise breakdown and correct answers are unavailable until the round is closed"));
    }

    @Test
    void inactiveAdminCannotReadResults() throws Exception {
        AuthPrincipal principal = activeAdmin();
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(inactive));

        mockMvc.perform(get("/api/v1/admin/results/competitions/{competitionId}/overview", UUID.randomUUID())
                        .with(authentication(authToken(principal))))
                .andExpect(status().isForbidden());
        verify(adminResultsService, never()).getCompetitionOverview(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void teamRoleCannotReadAdminResults() throws Exception {
        AuthPrincipal team = new AuthPrincipal(UUID.randomUUID(), "team", "Team", AuthPrincipal.Role.TEAM);
        mockMvc.perform(get("/api/v1/admin/results/competitions/{competitionId}/rounds/{roundId}",
                        UUID.randomUUID(), UUID.randomUUID())
                        .with(authentication(new UsernamePasswordAuthenticationToken(
                                team, null, List.of(new SimpleGrantedAuthority(team.authority()))))))
                .andExpect(status().isForbidden());
        verify(adminResultsService, never()).getRoundResults(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    private AuthPrincipal activeAdmin() {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), "admin", "Admin", AuthPrincipal.Role.ADMIN);
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(admin));
        return principal;
    }

    private static UsernamePasswordAuthenticationToken authToken(AuthPrincipal principal) {
        return new UsernamePasswordAuthenticationToken(principal, null,
                List.of(new SimpleGrantedAuthority(principal.authority())));
    }
}
