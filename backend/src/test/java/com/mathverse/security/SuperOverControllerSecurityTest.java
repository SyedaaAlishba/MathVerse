package com.mathverse.security;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.question.TeamQuestionView;
import com.mathverse.submission.SubmissionResult;
import com.mathverse.superover.PauseCause;
import com.mathverse.superover.SuperOverAdminView;
import com.mathverse.superover.SuperOverController;
import com.mathverse.superover.SuperOverCreationRequest;
import com.mathverse.superover.SuperOverEligibilityTeamView;
import com.mathverse.superover.SuperOverEligibilityView;
import com.mathverse.superover.SuperOverService;
import com.mathverse.superover.SuperOverTeamView;
import com.mathverse.superover.TieBreak;
import com.mathverse.superover.TieBreakStatus;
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
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** MVC + security tests for {@link SuperOverController} (API Â§14); no answer keys exposed. */
@WebMvcTest(controllers = SuperOverController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class SuperOverControllerSecurityTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;


    @Autowired private MockMvc mockMvc;

    @MockitoBean private SuperOverService superOverService;
    @MockitoBean private AdminUserRepository adminUserRepository;
    @MockitoBean private com.mathverse.team.TeamRepository teamRepository;
    @MockitoBean private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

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

    // --------------------------------------------------------------- admin

    @Test
    void adminEligibility_activeAdmin_returns200() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID competitionId = UUID.randomUUID();
        UUID eligibleTeamId = UUID.randomUUID();
        SuperOverEligibilityView view = new SuperOverEligibilityView(
                competitionId,
                com.mathverse.round.RoundStatus.RESULTS_VERIFIED,
                1350,
                3,
                List.of(new SuperOverEligibilityTeamView(eligibleTeamId, "Team Alpha", 1350, 3),
                        new SuperOverEligibilityTeamView(UUID.randomUUID(), "Team Beta", 1350, 3)),
                List.of());
        when(superOverService.getSuperOverEligibility(eq(competitionId), any(AdminUser.class))).thenReturn(view);

        mockMvc.perform(get("/api/v1/admin/super-over/eligibility")
                        .param("competitionId", competitionId.toString())
                        .with(adminAuthentication(principal)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(competitionId.toString()))
                .andExpect(jsonPath("$.round4Status").value("RESULTS_VERIFIED"))
                .andExpect(jsonPath("$.maxCumulativeScore").value(1350))
                .andExpect(jsonPath("$.round4CorrectAnswers").value(3))
                .andExpect(jsonPath("$.eligibleTeams").isArray())
                .andExpect(jsonPath("$.eligibleTeams[0].teamId").value(eligibleTeamId.toString()))
                .andExpect(jsonPath("$.eligibleTeams[0].teamName").value("Team Alpha"))
                .andExpect(jsonPath("$.eligibleTeams[0].cumulativeScore").value(1350))
                .andExpect(jsonPath("$.eligibleTeams[0].round4CorrectAnswers").value(3))
                // no answer keys / correctness / per-question data on this preview
                .andExpect(jsonPath("$.eligibleTeams[0].isCorrect").doesNotExist())
                .andExpect(jsonPath("$.isCorrect").doesNotExist());

        verify(superOverService).getSuperOverEligibility(eq(competitionId), any(AdminUser.class));
    }

    @Test
    void adminEligibility_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/admin/super-over/eligibility").param("competitionId", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminEligibility_teamRole_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/admin/super-over/eligibility")
                        .param("competitionId", UUID.randomUUID().toString())
                        .with(user("team1").roles("TEAM")))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminEligibility_inactiveAdmin_returns403() throws Exception {
        UUID adminId = UUID.randomUUID();
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(adminUserRepository.findById(adminId)).thenReturn(Optional.of(inactive));
        AuthPrincipal principal = new AuthPrincipal(adminId, "admin", "Admin", AuthPrincipal.Role.ADMIN);

        mockMvc.perform(get("/api/v1/admin/super-over/eligibility")
                        .param("competitionId", UUID.randomUUID().toString())
                        .with(adminAuthentication(principal)))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminEligibility_missingCompetitionId_returns400() throws Exception {
        mockMvc.perform(get("/api/v1/admin/super-over/eligibility").with(adminAuthentication(stubAdmin())))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminEligibility_round4NotVerified_returns409() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID competitionId = UUID.randomUUID();
        when(superOverService.getSuperOverEligibility(eq(competitionId), any(AdminUser.class)))
                .thenThrow(new InvalidStateTransitionException("Round 4 results are not verified"));

        mockMvc.perform(get("/api/v1/admin/super-over/eligibility")
                        .param("competitionId", competitionId.toString())
                        .with(adminAuthentication(principal)))
                .andExpect(status().isConflict());
    }

    @Test
    void adminCreate_activeAdmin_csrf_returns201() throws Exception {
        AuthPrincipal principal = stubAdmin();
        TieBreak tb = tieBreak(UUID.randomUUID());
        UUID tieBreakId = tb.getId();
        when(superOverService.createSuperOver(any(SuperOverCreationRequest.class), any(AdminUser.class))).thenReturn(tb);
        when(superOverService.getAdminView(tieBreakId)).thenReturn(adminView(tieBreakId));

        mockMvc.perform(post("/api/v1/admin/super-over")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"competitionId\":\"" + UUID.randomUUID() + "\",\"participantTeamIds\":[\"" + UUID.randomUUID() + "\",\"" + UUID.randomUUID() + "\"],\"durationSeconds\":300}")
                        .with(adminAuthentication(principal))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tieBreakId").value(tieBreakId.toString()))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.questions").isArray());
    }

    @Test
    void adminCreate_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/admin/super-over").contentType(MediaType.APPLICATION_JSON).with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminCreate_teamRole_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/super-over").contentType(MediaType.APPLICATION_JSON)
                        .content(creationBody())
                        .with(user("team1").roles("TEAM")).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCreate_adminWithoutCsrf_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/super-over").contentType(MediaType.APPLICATION_JSON)
                        .with(adminAuthentication(stubAdmin())))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCreate_inactiveAdmin_returns403() throws Exception {
        UUID adminId = UUID.randomUUID();
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(adminUserRepository.findById(adminId)).thenReturn(Optional.of(inactive));
        AuthPrincipal principal = new AuthPrincipal(adminId, "admin", "Admin", AuthPrincipal.Role.ADMIN);

        mockMvc.perform(post("/api/v1/admin/super-over").contentType(MediaType.APPLICATION_JSON)
                        .content(creationBody())
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminStartQuestion_activeAdmin_returns200() throws Exception {
        AuthPrincipal principal = stubAdmin();
        TieBreak tb = tieBreak(UUID.randomUUID());
        UUID tieBreakId = tb.getId();
        when(superOverService.startQuestion(eq(tieBreakId), any(AdminUser.class))).thenReturn(tb);
        when(superOverService.getAdminView(tieBreakId)).thenReturn(adminView(tieBreakId));

        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/start-question")
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tieBreakId").value(tieBreakId.toString()));
    }

    @Test
    void adminStartQuestion_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/admin/super-over/" + UUID.randomUUID() + "/start-question").with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminStartQuestion_teamRole_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/super-over/" + UUID.randomUUID() + "/start-question")
                        .with(user("team1").roles("TEAM")).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminStartQuestion_invalidTransition_returns409() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID tieBreakId = UUID.randomUUID();
        when(superOverService.startQuestion(eq(tieBreakId), any(AdminUser.class)))
                .thenThrow(new InvalidStateTransitionException("already active"));
        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/start-question")
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    void adminPause_activeAdmin_returns200() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID tieBreakId = UUID.randomUUID();
        TieBreak paused = tieBreak(tieBreakId);
        when(superOverService.pauseSuperOver(eq(tieBreakId), any(AdminUser.class))).thenReturn(paused);
        when(superOverService.getAdminView(tieBreakId)).thenReturn(adminView(tieBreakId));

        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/pause")
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tieBreakId").value(tieBreakId.toString()));
        verify(superOverService).pauseSuperOver(eq(tieBreakId), any(AdminUser.class));
    }

    @Test
    void adminPause_unauthenticated_returns401_andTeamRole_returns403_andCsrf_returns403() throws Exception {
        UUID tieBreakId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/pause").with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/pause")
                        .with(user("team1").roles("TEAM")).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/pause")
                        .with(adminAuthentication(stubAdmin())))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminResume_activeAdmin_returns200() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID tieBreakId = UUID.randomUUID();
        TieBreak resumed = tieBreak(tieBreakId);
        when(superOverService.resumeSuperOver(eq(tieBreakId), any(AdminUser.class))).thenReturn(resumed);
        when(superOverService.getAdminView(tieBreakId)).thenReturn(adminView(tieBreakId));

        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/resume")
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tieBreakId").value(tieBreakId.toString()));
        verify(superOverService).resumeSuperOver(eq(tieBreakId), any(AdminUser.class));
    }

    @Test
    void adminResume_unauthenticated_returns401_andTeamRole_returns403() throws Exception {
        UUID tieBreakId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/resume").with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/resume")
                        .with(user("team1").roles("TEAM")).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminRecoverLegacyPauseCause_activeAdmin_returns200_andPassesSelection() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID tieBreakId = UUID.randomUUID();
        TieBreak recovered = tieBreak(tieBreakId);
        when(superOverService.recoverLegacyPauseCause(
                eq(tieBreakId), any(AdminUser.class), eq(PauseCause.INDEPENDENT))).thenReturn(recovered);
        when(superOverService.getAdminView(tieBreakId)).thenReturn(adminView(tieBreakId));

        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/recover-pause-cause")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pauseCause\":\"INDEPENDENT\"}")
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tieBreakId").value(tieBreakId.toString()));
        verify(superOverService).recoverLegacyPauseCause(
                eq(tieBreakId), any(AdminUser.class), eq(PauseCause.INDEPENDENT));
    }

    @Test
    void adminRecoverLegacyPauseCause_unauthenticated_returns401_andTeamRole_returns403_andCsrf_returns403() throws Exception {
        UUID tieBreakId = UUID.randomUUID();
        String body = "{\"pauseCause\":\"GLOBAL\"}";
        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/recover-pause-cause")
                        .contentType(MediaType.APPLICATION_JSON).content(body).with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/recover-pause-cause")
                        .contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(user("team1").roles("TEAM")).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/recover-pause-cause")
                        .contentType(MediaType.APPLICATION_JSON).content(body)
                        .with(adminAuthentication(stubAdmin())))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminRecoverLegacyPauseCause_invalidCause_returns400() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID tieBreakId = UUID.randomUUID();
        when(superOverService.recoverLegacyPauseCause(
                eq(tieBreakId), any(AdminUser.class), eq(PauseCause.NONE)))
                .thenThrow(new InvalidRequestException("selectedPauseCause must be INDEPENDENT or GLOBAL"));

        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/recover-pause-cause")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pauseCause\":\"NONE\"}")
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminRecoverLegacyPauseCause_missingCause_returns400() throws Exception {
        mockMvc.perform(post("/api/v1/admin/super-over/" + UUID.randomUUID() + "/recover-pause-cause")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .with(adminAuthentication(stubAdmin())).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminResolve_activeAdmin_returns200() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID tieBreakId = UUID.randomUUID();
        UUID winnerTeamId = UUID.randomUUID();
        TieBreak resolved = tieBreak(tieBreakId);
        when(superOverService.resolveSuperOver(eq(tieBreakId), any(AdminUser.class), eq("Admin resolved tie"), eq(winnerTeamId)))
                .thenReturn(resolved);
        when(superOverService.getAdminView(tieBreakId)).thenReturn(adminView(tieBreakId));

        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/resolve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionNote\":\"Admin resolved tie\",\"winnerTeamId\":\"" + winnerTeamId + "\"}")
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    void adminResolve_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/admin/super-over/" + UUID.randomUUID() + "/resolve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionNote\":\"note\",\"winnerTeamId\":\"" + UUID.randomUUID() + "\"}")
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminResolve_missingResolutionNote_returns400() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID tieBreakId = UUID.randomUUID();
        when(superOverService.resolveSuperOver(eq(tieBreakId), any(AdminUser.class), isNull(), any(UUID.class)))
                .thenThrow(new InvalidRequestException("resolutionNote is required"));

        mockMvc.perform(post("/api/v1/admin/super-over/" + tieBreakId + "/resolve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"winnerTeamId\":\"" + UUID.randomUUID() + "\"}")
                        .with(adminAuthentication(principal)).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminGet_activeAdmin_returns200() throws Exception {
        AuthPrincipal principal = stubAdmin();
        UUID tieBreakId = UUID.randomUUID();
        when(superOverService.getAdminView(tieBreakId)).thenReturn(adminView(tieBreakId));
        mockMvc.perform(get("/api/v1/admin/super-over/" + tieBreakId).with(adminAuthentication(principal)))
                .andExpect(status().isOk());
    }

    @Test
    void adminGet_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/admin/super-over/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
    }

    @Test
    void adminGet_teamRole_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/admin/super-over/" + UUID.randomUUID()).with(user("team1").roles("TEAM")))
                .andExpect(status().isForbidden());
    }

    // --------------------------------------------------------------- team

    @Test
    void teamSuperOver_participatingTeam_returns200_noAnswerKeys() throws Exception {
        UUID teamId = UUID.randomUUID();
        SuperOverTeamView view = new SuperOverTeamView(
                UUID.randomUUID(), UUID.randomUUID(), TieBreakStatus.ACTIVE, (short) 1, null, null, null, true, List.of(), List.of());
        when(superOverService.getTeamView(teamId)).thenReturn(view);

        mockMvc.perform(get("/api/v1/team/super-over").with(teamAuthentication(teamId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.participating").value(true))
                .andExpect(jsonPath("$.answerKey").doesNotExist())
                .andExpect(jsonPath("$.isCorrect").doesNotExist());
    }

    @Test
    void teamSuperOver_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/team/super-over")).andExpect(status().isUnauthorized());
    }

    @Test
    void teamSuperOver_adminRole_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/team/super-over").with(adminAuthentication(stubAdmin())))
                .andExpect(status().isForbidden());
    }

    @Test
    void teamSuperOver_nonParticipant_forbidden() throws Exception {
        UUID teamId = UUID.randomUUID();
        when(superOverService.getTeamView(teamId)).thenThrow(new ForbiddenOperationException("not a participant"));
        mockMvc.perform(get("/api/v1/team/super-over").with(teamAuthentication(teamId)))
                .andExpect(status().isForbidden());
    }

    @Test
    void teamCurrentQuestion_returns200_noAnswerKeys() throws Exception {
        UUID teamId = UUID.randomUUID();
        TeamQuestionView question = new TeamQuestionView(
                UUID.randomUUID(), com.mathverse.question.QuestionScope.SUPER_OVER, "Q?",
                com.mathverse.question.ContentFormat.PLAIN_TEXT, null, null,
                com.mathverse.question.QuestionDifficulty.HARD, 0,
                List.of(new TeamQuestionView.TeamQuestionOptionView(UUID.randomUUID(),
                        com.mathverse.question.OptionLabel.A, "1", com.mathverse.question.ContentFormat.PLAIN_TEXT, null, null)));
        when(superOverService.getCurrentQuestionForTeam(teamId)).thenReturn(List.of(question));

        mockMvc.perform(get("/api/v1/team/super-over/questions/current").with(teamAuthentication(teamId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].points").value(0))
                .andExpect(jsonPath("$[0].options[0].isCorrect").doesNotExist())
                .andExpect(jsonPath("$[0].isCorrect").doesNotExist());
    }

    @Test
    void teamCurrentQuestion_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/team/super-over/questions/current")).andExpect(status().isUnauthorized());
    }

    @Test
    void teamCurrentQuestion_adminRole_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/team/super-over/questions/current").with(adminAuthentication(stubAdmin())))
                .andExpect(status().isForbidden());
    }

    @Test
    void teamSubmission_participatingTeam_csrf_returns201() throws Exception {
        UUID teamId = UUID.randomUUID();
        UUID tieBreakQuestionId = UUID.randomUUID();
        UUID optionId = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        when(superOverService.acceptSuperOverAnswer(eq(teamId), eq(tieBreakQuestionId), eq(optionId)))
                .thenReturn(new SubmissionResult(submissionId, questionId, java.time.Instant.now(), false));

        mockMvc.perform(post("/api/v1/team/super-over/questions/" + tieBreakQuestionId + "/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"selectedOptionId\":\"" + optionId + "\"}")
                        .with(teamAuthentication(teamId)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.submissionId").value(submissionId.toString()))
                .andExpect(jsonPath("$.isCorrect").doesNotExist())
                .andExpect(jsonPath("$.pointsAwarded").doesNotExist());

        verify(superOverService).acceptSuperOverAnswer(teamId, tieBreakQuestionId, optionId);
    }

    @Test
    void teamSubmission_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/team/super-over/questions/" + UUID.randomUUID() + "/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"selectedOptionId\":\"" + UUID.randomUUID() + "\"}").with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void teamSubmission_adminRole_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/team/super-over/questions/" + UUID.randomUUID() + "/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"selectedOptionId\":\"" + UUID.randomUUID() + "\"}")
                        .with(adminAuthentication(stubAdmin())).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void teamSubmission_withoutCsrf_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/team/super-over/questions/" + UUID.randomUUID() + "/submissions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"selectedOptionId\":\"" + UUID.randomUUID() + "\"}")
                        .with(teamAuthentication(UUID.randomUUID())))
                .andExpect(status().isForbidden());
    }

    // --------------------------------------------------------------- helpers

    private static String creationBody() {
        return "{\"competitionId\":\"" + UUID.randomUUID() + "\",\"participantTeamIds\":[\""
                + UUID.randomUUID() + "\",\"" + UUID.randomUUID() + "\"],\"durationSeconds\":300}";
    }

    private static RequestPostProcessor adminAuthentication(AuthPrincipal principal) {
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }

    private static RequestPostProcessor teamAuthentication(UUID teamId) {
        AuthPrincipal principal = new AuthPrincipal(teamId, "team1", "Team One", AuthPrincipal.Role.TEAM);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }

    private AuthPrincipal stubAdmin() {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), "admin", "Admin", AuthPrincipal.Role.ADMIN);
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(admin.getId()).thenReturn(principal.id());
        when(adminUserRepository.findById(principal.id())).thenReturn(Optional.of(admin));
        return principal;
    }

    private static TieBreak tieBreak(UUID id) {
        TieBreak tb = mock(TieBreak.class);
        when(tb.getId()).thenReturn(id);
        when(tb.getStatus()).thenReturn(TieBreakStatus.READY);
        when(tb.getCurrentQuestionNumber()).thenReturn((short) 0);
        return tb;
    }

    private static SuperOverAdminView adminView(UUID id) {
        return new SuperOverAdminView(id, UUID.randomUUID(), TieBreakStatus.READY, PauseCause.NONE, (short) 0,
                null, null, null, null, null, null, List.of(), List.of());
    }
}
