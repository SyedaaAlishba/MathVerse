package com.mathverse.submission;

import com.mathverse.auth.AuthPrincipal;
import com.mathverse.team.Team;
import com.mathverse.team.TeamRepository;
import com.mathverse.team.TeamStatus;
import com.mathverse.common.ConflictException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.question.QuestionService;
import com.mathverse.round.RoundRepository;
import com.mathverse.security.SecurityConfig;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SubmissionController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class SubmissionControllerTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;


    @Autowired private MockMvc mockMvc;

    @MockitoBean private SubmissionService submissionService;
    @MockitoBean private QuestionService questionService;
    @MockitoBean private RoundRepository roundRepository;
    @MockitoBean private TeamRepository teamRepository;
    @MockitoBean private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @BeforeEach
    void stubActiveTeams() {
        when(teamRepository.findById(any(UUID.class))).thenAnswer(invocation -> {
            UUID id = invocation.getArgument(0);
            Team team = org.mockito.Mockito.mock(Team.class);
            when(team.getId()).thenReturn(id);
            when(team.getStatus()).thenReturn(TeamStatus.ACTIVE);
            return Optional.of(team);
        });
    }

    @Test
    void submit_validRequest_returnsAcceptedContract_pathIds_andPrincipalTeamOnly() throws Exception {
        UUID teamId = UUID.randomUUID();
        UUID clientSuppliedTeamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();
        UUID submissionId = UUID.randomUUID();
        Instant acceptedAt = Instant.parse("2026-12-02T10:35:10Z");

        when(submissionService.acceptSubmission(teamId, roundId, questionId, selectedOptionId))
                .thenReturn(new SubmissionResult(submissionId, questionId, acceptedAt, false));

        mockMvc.perform(post("/api/v1/team/rounds/{roundId}/questions/{questionId}/submissions", roundId, questionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "teamId": "%s",
                                  "selectedOptionId": "%s"
                                }
                                """.formatted(clientSuppliedTeamId, selectedOptionId))
                        .with(teamAuthentication(teamId)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.submissionId").value(submissionId.toString()))
                .andExpect(jsonPath("$.questionId").value(questionId.toString()))
                .andExpect(jsonPath("$.acceptedAt").value("2026-12-02T10:35:10Z"))
                .andExpect(jsonPath("$.alreadyAccepted").value(false))
                .andExpect(jsonPath("$.isCorrect").doesNotExist())
                .andExpect(jsonPath("$.correctness").doesNotExist())
                .andExpect(jsonPath("$.pointsAwarded").doesNotExist())
                .andExpect(jsonPath("$.answerKey").doesNotExist());

        verify(submissionService).acceptSubmission(teamId, roundId, questionId, selectedOptionId);
    }

    @Test
    void submit_bodyQuestionIdIsNotRequired_pathIdentifiesQuestion() throws Exception {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();
        when(submissionService.acceptSubmission(teamId, roundId, questionId, selectedOptionId))
                .thenReturn(new SubmissionResult(UUID.randomUUID(), questionId, Instant.now(), false));

        perform(roundId, questionId, teamId, "{\"selectedOptionId\":\"" + selectedOptionId + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
    }

    @Test
    void acceptedSubmissions_returnsOnlyAuthenticatedTeamsMinimalState() throws Exception {
        UUID teamId = UUID.randomUUID();
        UUID otherTeamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();
        when(submissionService.getAcceptedSubmissionsForRound(roundId, teamId)).thenReturn(List.of(
                new TeamAcceptedSubmissionView(questionId, selectedOptionId, "ACCEPTED")));

        String body = mockMvc.perform(get("/api/v1/team/rounds/{roundId}/submissions", roundId)
                        .param("teamId", otherTeamId.toString())
                        .with(teamAuthentication(teamId)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].questionId").value(questionId.toString()))
                .andExpect(jsonPath("$[0].selectedOptionId").value(selectedOptionId.toString()))
                .andExpect(jsonPath("$[0].status").value("ACCEPTED"))
                .andReturn().getResponse().getContentAsString();

        org.assertj.core.api.Assertions.assertThat(body)
                .doesNotContain("isCorrect", "correctOption", "answerKey", "points", "score", "teamId");
        verify(submissionService).getAcceptedSubmissionsForRound(roundId, teamId);
    }

    @Test
    void acceptedSubmissions_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/team/rounds/{roundId}/submissions", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void acceptedSubmissions_adminRole_returns403() throws Exception {
        AuthPrincipal admin = new AuthPrincipal(
                UUID.randomUUID(), "admin", "Admin", AuthPrincipal.Role.ADMIN);
        mockMvc.perform(get("/api/v1/team/rounds/{roundId}/submissions", UUID.randomUUID())
                        .with(authentication(new UsernamePasswordAuthenticationToken(
                                admin, null, List.of(new SimpleGrantedAuthority(admin.authority())))))
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void submit_nullSelectedOption_returns400ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();

        expectApiError(perform(roundId, questionId, UUID.randomUUID(), "{\"selectedOptionId\":null}"),
                400, "INVALID_REQUEST")
                .andExpect(jsonPath("$.details[0].field").value("selectedOptionId"));

        verifyNoInteractions(submissionService);
    }

    @Test
    void submit_missingSelectedOption_returns400ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();

        expectApiError(perform(roundId, questionId, UUID.randomUUID(), "{}"), 400, "INVALID_REQUEST")
                .andExpect(jsonPath("$.details[0].field").value("selectedOptionId"));

        verifyNoInteractions(submissionService);
    }

    @Test
    void submit_malformedSelectedOption_returns400ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();

        expectApiError(perform(roundId, questionId, UUID.randomUUID(), "{\"selectedOptionId\":\"not-a-uuid\"}"),
                400, "INVALID_REQUEST");

        verifyNoInteractions(submissionService);
    }

    @Test
    void submit_emptySelectedOption_returns400ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();

        expectApiError(perform(roundId, questionId, UUID.randomUUID(), "{\"selectedOptionId\":\"\"}"),
                400, "INVALID_REQUEST");

        verifyNoInteractions(submissionService);
    }

    @Test
    void submit_invalidRequest_returns400ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();
        doThrow(new InvalidRequestException("selectedOptionId is required"))
                .when(submissionService).acceptSubmission(any(), any(), any(), any());

        ResultActions result = perform(roundId, questionId, UUID.randomUUID(),
                "{\"selectedOptionId\":\"" + selectedOptionId + "\"}");

        expectApiError(result, 400, "INVALID_REQUEST");
    }

    @Test
    void submit_notFound_returns404ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();
        doThrow(new ResourceNotFoundException("not found"))
                .when(submissionService).acceptSubmission(any(), any(), any(), any());

        ResultActions result = perform(roundId, questionId, UUID.randomUUID(),
                "{\"selectedOptionId\":\"" + selectedOptionId + "\"}");

        expectApiError(result, 404, "NOT_FOUND");
    }

    @Test
    void submit_invalidState_returns409ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();
        doThrow(new InvalidStateTransitionException("invalid"))
                .when(submissionService).acceptSubmission(any(), any(), any(), any());

        ResultActions result = perform(roundId, questionId, UUID.randomUUID(),
                "{\"selectedOptionId\":\"" + selectedOptionId + "\"}");

        expectApiError(result, 409, "INVALID_STATE_TRANSITION");
    }

    @Test
    void submit_conflict_returns409ApiError() throws Exception {
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID selectedOptionId = UUID.randomUUID();
        doThrow(new ConflictException("different answer"))
                .when(submissionService).acceptSubmission(any(), any(), any(), any());

        ResultActions result = perform(roundId, questionId, UUID.randomUUID(),
                "{\"selectedOptionId\":\"" + selectedOptionId + "\"}");

        expectApiError(result, 409, "CONFLICT");
    }

    private ResultActions perform(UUID roundId, UUID questionId, UUID teamId, String content) throws Exception {
        return mockMvc.perform(post("/api/v1/team/rounds/{roundId}/questions/{questionId}/submissions", roundId, questionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(content)
                .with(teamAuthentication(teamId)).with(csrf()));
    }

    private static ResultActions expectApiError(ResultActions result, int status, String code) throws Exception {
        return result
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.path").isString())
                .andExpect(jsonPath("$.timestamp").isString())
                .andExpect(jsonPath("$.details").isArray());
    }

    @Test
    void teamQuestions_neverExposeAnswerKeys() throws Exception {
        UUID teamId = UUID.randomUUID();
        UUID roundId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        UUID optionId = UUID.randomUUID();

        com.mathverse.question.TeamQuestionView teamQuestion = new com.mathverse.question.TeamQuestionView(
                questionId,
                com.mathverse.question.QuestionScope.MAIN,
                "What is 2 + 2?",
                com.mathverse.question.ContentFormat.PLAIN_TEXT,
                null, null,
                com.mathverse.question.QuestionDifficulty.EASY,
                100,
                List.of(new com.mathverse.question.TeamQuestionView.TeamQuestionOptionView(
                        optionId,
                        com.mathverse.question.OptionLabel.A,
                        "4",
                        com.mathverse.question.ContentFormat.PLAIN_TEXT,
                        null, null))
        );

        when(submissionService.getPublishedQuestionsForRound(roundId, teamId)).thenReturn(List.of(teamQuestion));

        String body = mockMvc.perform(get("/api/v1/team/rounds/{roundId}/questions", roundId)
                        .with(teamAuthentication(teamId)).with(csrf()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        // team-safe contract: no answer keys anywhere in the payload
        org.assertj.core.api.Assertions.assertThat(body)
                .doesNotContain("isCorrect")
                .doesNotContain("answerKey")
                .doesNotContain("correctOption")
                .doesNotContain("correctAnswer")
                .doesNotContain("is_correct")
                .doesNotContain("internal answer");
        mockMvc.perform(get("/api/v1/team/rounds/{roundId}/questions", roundId)
                        .with(teamAuthentication(teamId)).with(csrf()))
                .andExpect(jsonPath("$[0].options[0].isCorrect").doesNotExist())
                .andExpect(jsonPath("$[0].options[0].answerKey").doesNotExist())
                .andExpect(jsonPath("$[0].options[0].correctOptionId").doesNotExist())
                .andExpect(jsonPath("$[0].correctOptionLabel").doesNotExist())
                .andExpect(jsonPath("$[0].isCorrect").doesNotExist());
    }

    private static RequestPostProcessor teamAuthentication(UUID teamId) {
        AuthPrincipal principal = new AuthPrincipal(teamId, "team1", "Team One", AuthPrincipal.Role.TEAM);
        return authentication(new UsernamePasswordAuthenticationToken(
                principal, null, List.of(new SimpleGrantedAuthority(principal.authority()))));
    }
}
