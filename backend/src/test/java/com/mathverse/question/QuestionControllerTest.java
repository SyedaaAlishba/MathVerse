package com.mathverse.question;

import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.round.Round;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MockMvc tests for {@link QuestionController}: success, validation errors,
 * unauthorized (401), forbidden TEAM (403), inactive admin (403), CSRF (403),
 * not found (404) and invalid state transitions (409).
 */
@WebMvcTest(controllers = QuestionController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(com.mathverse.security.SecurityConfig.class)
@ActiveProfiles("test")
class QuestionControllerTest {

    @MockitoBean com.mathverse.leaderboard.AdminLeaderboardService adminLeaderboardService;


    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private QuestionService questionService;

    @MockitoBean
    private AdminUserRepository adminUserRepository;

    private static final UUID ADMIN_ID = UUID.randomUUID();
    private static final UUID ROUND_ID = UUID.randomUUID();
    private static final UUID QUESTION_ID = UUID.randomUUID();

    private static final List<QuestionInput.QuestionOptionInput> VALID_OPTIONS = List.of(
            new QuestionInput.QuestionOptionInput(OptionLabel.A, "4", ContentFormat.PLAIN_TEXT, null, null, true),
            new QuestionInput.QuestionOptionInput(OptionLabel.B, "5", ContentFormat.PLAIN_TEXT, null, null, false),
            new QuestionInput.QuestionOptionInput(OptionLabel.C, "6", ContentFormat.PLAIN_TEXT, null, null, false),
            new QuestionInput.QuestionOptionInput(OptionLabel.D, "7", ContentFormat.PLAIN_TEXT, null, null, false)
    );

    private static final QuestionInput VALID_INPUT = new QuestionInput(
            ROUND_ID, QuestionScope.MAIN, "What is 2 + 2?", ContentFormat.PLAIN_TEXT, null, null,
            QuestionDifficulty.EASY, 100, VALID_OPTIONS
    );

    // --------------------------------------------------------------- create

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @Test
    void createQuestion_activeAdmin_returns201AndView() throws Exception {
        stubActiveAdmin();
        Question created = question(QuestionScope.MAIN, QUESTION_ID, ROUND_ID, QuestionStatus.DRAFT);
        when(questionService.createQuestion(eq(VALID_INPUT), any(AdminUser.class)))
                .thenReturn(created);

        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(QUESTION_ID.toString()))
                .andExpect(jsonPath("$.roundId").value(ROUND_ID.toString()))
                .andExpect(jsonPath("$.questionScope").value("MAIN"))
                .andExpect(jsonPath("$.questionText").value("What is 2 + 2?"))
                .andExpect(jsonPath("$.difficulty").value("EASY"))
                .andExpect(jsonPath("$.points").value(100))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                // no answer keys, no admin entities
                .andExpect(jsonPath("$.isCorrect").doesNotExist())
                .andExpect(jsonPath("$.createdBy").doesNotExist());

        verify(questionService).createQuestion(eq(VALID_INPUT), any(AdminUser.class));
    }

    @Test
    void createQuestion_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(csrf()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void createQuestion_teamRole_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(user("team1").roles("TEAM"))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void createQuestion_withoutCsrf_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void createQuestion_inactiveAdmin_returns403() throws Exception {
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(inactive.getId()).thenReturn(ADMIN_ID);
        when(adminUserRepository.findById(ADMIN_ID)).thenReturn(Optional.of(inactive));

        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService);
    }

    @Test
    void createQuestion_validationError_returns400() throws Exception {
        stubActiveAdmin();
        when(questionService.createQuestion(eq(VALID_INPUT), any(AdminUser.class)))
                .thenThrow(new IllegalArgumentException("questionText must not be blank"));

        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        verify(questionService).createQuestion(eq(VALID_INPUT), any(AdminUser.class));
    }

    @Test
    void createQuestion_roundNotFound_returns404() throws Exception {
        stubActiveAdmin();
        when(questionService.createQuestion(eq(VALID_INPUT), any(AdminUser.class)))
                .thenThrow(new IllegalArgumentException("Round not found: " + ROUND_ID));

        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        verify(questionService).createQuestion(eq(VALID_INPUT), any(AdminUser.class));
    }

    // --------------------------------------------------------------- update draft

    @Test
    void updateDraftQuestion_activeAdmin_returns200AndView() throws Exception {
        stubActiveAdmin();
        Question updated = question(QuestionScope.MAIN, QUESTION_ID, ROUND_ID, QuestionStatus.DRAFT);
        when(questionService.updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class)))
                .thenReturn(updated);

        mockMvc.perform(put("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(QUESTION_ID.toString()))
                .andExpect(jsonPath("$.status").value("DRAFT"));

        verify(questionService).updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class));
    }

    @Test
    void updateDraftQuestion_publishedQuestion_returns409() throws Exception {
        stubActiveAdmin();
        when(questionService.updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class)))
                .thenThrow(new IllegalStateException("Published or archived questions cannot be edited"));

        mockMvc.perform(put("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        verify(questionService).updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class));
    }

    @Test
    void updateDraftQuestion_questionNotFound_returns404() throws Exception {
        stubActiveAdmin();
        when(questionService.updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class)))
                .thenThrow(new IllegalArgumentException("Question not found: " + QUESTION_ID));

        mockMvc.perform(put("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        verify(questionService).updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class));
    }

    // --------------------------------------------------------------- patch

    @Test
    void patchQuestion_activeAdmin_returns200AndView() throws Exception {
        stubActiveAdmin();
        Question updated = question(QuestionScope.MAIN, QUESTION_ID, ROUND_ID, QuestionStatus.DRAFT);
        when(questionService.updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class)))
                .thenReturn(updated);

        mockMvc.perform(patch("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(QUESTION_ID.toString()))
                .andExpect(jsonPath("$.status").value("DRAFT"));

        verify(questionService).updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class));
    }

    @Test
    void patchQuestion_malformedInput_returns400Not500() throws Exception {
        stubActiveAdmin();

        mockMvc.perform(patch("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ }")
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        verifyNoInteractions(questionService);
    }

    @Test
    void patchQuestion_validationError_returns400() throws Exception {
        stubActiveAdmin();
        when(questionService.updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class)))
                .thenThrow(new IllegalArgumentException("Question must have exactly 1 correct option"));

        mockMvc.perform(patch("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void patchQuestion_publishedQuestion_returns409() throws Exception {
        stubActiveAdmin();
        when(questionService.updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class)))
                .thenThrow(new IllegalStateException("Published or archived questions cannot be edited"));

        mockMvc.perform(patch("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void patchQuestion_questionNotFound_returns404() throws Exception {
        stubActiveAdmin();
        when(questionService.updateDraftQuestion(eq(QUESTION_ID), eq(VALID_INPUT), any(AdminUser.class)))
                .thenThrow(new IllegalArgumentException("Question not found: " + QUESTION_ID));

        mockMvc.perform(patch("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void patchQuestion_teamRole_returns403() throws Exception {
        mockMvc.perform(patch("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(user("team1").roles("TEAM"))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void patchQuestion_withoutCsrf_returns403() throws Exception {
        mockMvc.perform(patch("/api/v1/admin/questions/" + QUESTION_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(VALID_INPUT))
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void createQuestion_malformedInput_returns400Not500() throws Exception {
        stubActiveAdmin();

        mockMvc.perform(post("/api/v1/admin/questions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ }")
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        verifyNoInteractions(questionService);
    }

    // --------------------------------------------------------------- mark ready

    @Test
    void markReady_activeAdmin_returns200AndView() throws Exception {
        stubActiveAdmin();
        Question ready = question(QuestionScope.MAIN, QUESTION_ID, ROUND_ID, QuestionStatus.READY);
        when(questionService.markReady(eq(QUESTION_ID), any(AdminUser.class)))
                .thenReturn(ready);

        mockMvc.perform(post("/api/v1/admin/questions/" + QUESTION_ID + "/ready")
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(QUESTION_ID.toString()))
                .andExpect(jsonPath("$.status").value("READY"));

        verify(questionService).markReady(eq(QUESTION_ID), any(AdminUser.class));
    }

    @Test
    void markReady_notDraft_returns409() throws Exception {
        stubActiveAdmin();
        when(questionService.markReady(eq(QUESTION_ID), any(AdminUser.class)))
                .thenThrow(new IllegalStateException("Only DRAFT questions can be marked READY"));

        mockMvc.perform(post("/api/v1/admin/questions/" + QUESTION_ID + "/ready")
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        verify(questionService).markReady(eq(QUESTION_ID), any(AdminUser.class));
    }

    @Test
    void markReady_invalidOptions_returns409() throws Exception {
        stubActiveAdmin();
        when(questionService.markReady(eq(QUESTION_ID), any(AdminUser.class)))
                .thenThrow(new IllegalStateException("Question must have 4 options and exactly 1 correct option before READY"));

        mockMvc.perform(post("/api/v1/admin/questions/" + QUESTION_ID + "/ready")
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));

        verify(questionService).markReady(eq(QUESTION_ID), any(AdminUser.class));
    }

    // ------------------------------------------------- round launch publication

    @Test
    void publishMainRoundQuestions_conflictingStandaloneRoute_isNotExposed() throws Exception {
        stubActiveAdmin();

        mockMvc.perform(post("/api/v1/admin/questions/publish-main")
                        .param("roundId", ROUND_ID.toString())
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(questionService);
    }

    // --------------------------------------------------------------- prepared super over discovery

    @Test
    void getPreparedSuperOverQuestions_activeAdmin_returns200ListWithoutAnswerKeys() throws Exception {
        stubActiveAdmin();
        UUID optionId = UUID.randomUUID();
        SuperOverPreparedQuestionView prepared = new SuperOverPreparedQuestionView(
                QUESTION_ID,
                QuestionScope.SUPER_OVER,
                "Which integer is prime?",
                ContentFormat.PLAIN_TEXT,
                null,
                null,
                QuestionDifficulty.HARD,
                0,
                QuestionStatus.READY,
                Instant.parse("2027-01-15T08:00:00Z"),
                List.of(new TeamQuestionView.TeamQuestionOptionView(
                        optionId, OptionLabel.A, "2", ContentFormat.PLAIN_TEXT, null, null))
        );
        when(questionService.getPreparedSuperOverQuestions()).thenReturn(List.of(prepared));

        mockMvc.perform(get("/api/v1/admin/questions/super-over/prepared")
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].id").value(QUESTION_ID.toString()))
                .andExpect(jsonPath("$[0].questionScope").value("SUPER_OVER"))
                .andExpect(jsonPath("$[0].questionText").value("Which integer is prime?"))
                .andExpect(jsonPath("$[0].difficulty").value("HARD"))
                .andExpect(jsonPath("$[0].points").value(0))
                .andExpect(jsonPath("$[0].status").value("READY"))
                .andExpect(jsonPath("$[0].options[0].id").value(optionId.toString()))
                .andExpect(jsonPath("$[0].options[0].optionLabel").value("A"))
                // no correct answers / answer keys
                .andExpect(jsonPath("$[0].isCorrect").doesNotExist())
                .andExpect(jsonPath("$[0].options[0].isCorrect").doesNotExist());

        verify(questionService).getPreparedSuperOverQuestions();
    }

    @Test
    void getPreparedSuperOverQuestions_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/admin/questions/super-over/prepared"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void getPreparedSuperOverQuestions_teamRole_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/admin/questions/super-over/prepared")
                        .with(user("team1").roles("TEAM")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void getPreparedSuperOverQuestions_inactiveAdmin_returns403() throws Exception {
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(inactive.getId()).thenReturn(ADMIN_ID);
        when(adminUserRepository.findById(ADMIN_ID)).thenReturn(Optional.of(inactive));

        mockMvc.perform(get("/api/v1/admin/questions/super-over/prepared")
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService);
    }

    // --------------------------------------------------------------- publish super over

    @Test
    void publishSuperOverQuestions_activeAdmin_returns200List() throws Exception {
        stubActiveAdmin();
        Question so = question(QuestionScope.SUPER_OVER, QUESTION_ID, null, QuestionStatus.PUBLISHED);
        when(questionService.publishSuperOverQuestions(anyList(), any(AdminUser.class)))
                .thenReturn(List.of(so));

        mockMvc.perform(post("/api/v1/admin/questions/publish-super-over")
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionIds\":[\"" + QUESTION_ID + "\"]}")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].id").value(QUESTION_ID.toString()))
                .andExpect(jsonPath("$[0].roundId").isEmpty())
                .andExpect(jsonPath("$[0].questionScope").value("SUPER_OVER"));

        verify(questionService).publishSuperOverQuestions(anyList(), any(AdminUser.class));
    }

    @Test
    void publishSuperOverQuestions_notFive_returns200WithOnePublished() throws Exception {
        stubActiveAdmin();
        Question so = question(QuestionScope.SUPER_OVER, QUESTION_ID, null, QuestionStatus.PUBLISHED);
        // Only 3 READY questions exist (not 5), but publishing 1 should still work
        when(questionService.publishSuperOverQuestions(anyList(), any(AdminUser.class)))
                .thenReturn(List.of(so));

        mockMvc.perform(post("/api/v1/admin/questions/publish-super-over")
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionIds\":[\"" + QUESTION_ID + "\"]}")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].id").value(QUESTION_ID.toString()))
                .andExpect(jsonPath("$[0].questionScope").value("SUPER_OVER"));

        verify(questionService).publishSuperOverQuestions(anyList(), any(AdminUser.class));
    }

    @Test
    void publishSuperOverQuestions_tooMany_returns400() throws Exception {
        stubActiveAdmin();
        when(questionService.publishSuperOverQuestions(anyList(), any(AdminUser.class)))
                .thenThrow(new InvalidRequestException("Select one or two distinct prepared Super Over question IDs"));

        mockMvc.perform(post("/api/v1/admin/questions/publish-super-over")
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionIds\":[\"" + UUID.randomUUID() + "\", \"" + UUID.randomUUID() + "\", \"" + UUID.randomUUID() + "\"]}")
                        .with(csrf()))
                .andExpect(status().isBadRequest());

        verify(questionService).publishSuperOverQuestions(anyList(), any(AdminUser.class));
    }

    // --------------------------------------------------------------- archive

    @Test
    void archiveQuestion_activeAdmin_returns204() throws Exception {
        stubActiveAdmin();
        Question archived = question(QuestionScope.MAIN, QUESTION_ID, ROUND_ID, QuestionStatus.ARCHIVED);
        when(questionService.archiveQuestion(eq(QUESTION_ID), any(AdminUser.class)))
                .thenReturn(archived);

        mockMvc.perform(delete("/api/v1/admin/questions/" + QUESTION_ID)
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isNoContent());

        verify(questionService).archiveQuestion(eq(QUESTION_ID), any(AdminUser.class));
    }

    @Test
    void archiveQuestion_questionNotFound_returns404() throws Exception {
        stubActiveAdmin();
        when(questionService.archiveQuestion(eq(QUESTION_ID), any(AdminUser.class)))
                .thenThrow(new IllegalArgumentException("Question not found: " + QUESTION_ID));

        mockMvc.perform(delete("/api/v1/admin/questions/" + QUESTION_ID)
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        verify(questionService).archiveQuestion(eq(QUESTION_ID), any(AdminUser.class));
    }

    @Test
    void archiveQuestion_withoutCsrf_returns403() throws Exception {
        mockMvc.perform(delete("/api/v1/admin/questions/" + QUESTION_ID)
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    // --------------------------------------------------------------- helpers

    private static AuthPrincipal principal(UUID id) {
        return new AuthPrincipal(id, "admin", "Admin", AuthPrincipal.Role.ADMIN);
    }

    private static RequestPostProcessor adminAuthentication(AuthPrincipal principal) {
        return authentication(new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority(principal.authority()))
        ));
    }

    private void stubActiveAdmin() {
        AdminUser admin = mock(AdminUser.class);
        when(admin.getStatus()).thenReturn(AdminUserStatus.ACTIVE);
        when(admin.getId()).thenReturn(ADMIN_ID);
        when(adminUserRepository.findById(ADMIN_ID)).thenReturn(Optional.of(admin));
    }

    private static Question question(QuestionScope questionScope, UUID id, UUID roundId, QuestionStatus status) {
        Round round = mock(Round.class);
        when(round.getId()).thenReturn(roundId);
        Question q = new Question();
        ReflectionTestUtils.setField(q, "id", id);
        q.setRound(round);
        q.setQuestionScope(questionScope);
        q.setQuestionText("What is 2 + 2?");
        q.setContentFormat(ContentFormat.PLAIN_TEXT);
        q.setDifficulty(QuestionDifficulty.EASY);
        q.setPoints(100);
        q.setStatus(status);
        q.setCreatedAt(Instant.parse("2027-01-15T08:00:00Z"));
        q.setUpdatedAt(Instant.parse("2027-01-15T08:00:00Z"));
        return q;
    }
}
