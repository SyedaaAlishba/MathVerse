package com.mathverse.question;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.admin.AdminUser;
import com.mathverse.admin.AdminUserRepository;
import com.mathverse.admin.AdminUserStatus;
import com.mathverse.auth.AuthPrincipal;
import com.mathverse.round.Round;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Focused MockMvc tests for {@link AdminRoundQuestionController}:
 * admin retrieval incl. options + answer keys, round-scoped creation,
 * readiness validation, request validation (400 not 500), authorization,
 * CSRF, error contract; team role can never read answer keys.
 */
@WebMvcTest(controllers = AdminRoundQuestionController.class,
        excludeAutoConfiguration = UserDetailsServiceAutoConfiguration.class)
@Import(com.mathverse.security.SecurityConfig.class)
@ActiveProfiles("test")
class AdminRoundQuestionControllerTest {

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

    // --------------------------------------------------------------- GET admin questions

    @MockitoBean
    private com.mathverse.team.TeamRepository teamRepository;

    @MockitoBean
    private com.mathverse.auth.TeamSessionRegistry teamSessionRegistry;

    @Test
    void listRoundQuestions_activeAdmin_returnsQuestionsOptionsAndCorrectAnswerKeys() throws Exception {
        stubActiveAdmin();
        AdminQuestionView view = adminQuestion(QUESTION_ID, ROUND_ID, true);
        when(questionService.getAdminQuestionsForRound(ROUND_ID)).thenReturn(List.of(view));

        mockMvc.perform(get("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].id").value(QUESTION_ID.toString()))
                .andExpect(jsonPath("$[0].roundId").value(ROUND_ID.toString()))
                .andExpect(jsonPath("$[0].questionScope").value("MAIN"))
                .andExpect(jsonPath("$[0].questionText").value("What is 2 + 2?"))
                .andExpect(jsonPath("$[0].difficulty").value("EASY"))
                .andExpect(jsonPath("$[0].points").value(100))
                .andExpect(jsonPath("$[0].status").value("DRAFT"))
                .andExpect(jsonPath("$[0].options").isArray())
                .andExpect(jsonPath("$[0].options.length()").value(4))
                .andExpect(jsonPath("$[0].options[0].optionLabel").value("A"))
                .andExpect(jsonPath("$[0].options[0].optionText").value("4"))
                .andExpect(jsonPath("$[0].options[0].isCorrect").value(true))
                .andExpect(jsonPath("$[0].options[1].isCorrect").value(false))
                .andExpect(jsonPath("$[0].options[1].optionLabel").value("B"))
                .andExpect(jsonPath("$[0].options[2].isCorrect").value(false))
                .andExpect(jsonPath("$[0].options[3].isCorrect").value(false))
                .andExpect(jsonPath("$[0].createdBy").doesNotExist());

        verify(questionService).getAdminQuestionsForRound(ROUND_ID);
    }

    @Test
    void listRoundQuestions_roundNotFound_returns404() throws Exception {
        stubActiveAdmin();
        when(questionService.getAdminQuestionsForRound(ROUND_ID))
                .thenThrow(new IllegalArgumentException("Round not found: " + ROUND_ID));

        mockMvc.perform(get("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void listRoundQuestions_unauthenticated_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void listRoundQuestions_teamRole_returns403AndNeverExposesAnswerKeys() throws Exception {
        mockMvc.perform(get("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .with(user("team1").roles("TEAM"))
                        .with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.isCorrect").doesNotExist())
                .andExpect(jsonPath("$.options").doesNotExist())
                .andExpect(jsonPath("$.answerKey").doesNotExist());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void listRoundQuestions_inactiveAdmin_returns403() throws Exception {
        AdminUser inactive = mock(AdminUser.class);
        when(inactive.getStatus()).thenReturn(AdminUserStatus.INACTIVE);
        when(inactive.getId()).thenReturn(ADMIN_ID);
        when(adminUserRepository.findById(ADMIN_ID)).thenReturn(Optional.of(inactive));

        mockMvc.perform(get("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService);
    }

    @Test
    void listRoundQuestions_malformedRoundId_returns400() throws Exception {
        mockMvc.perform(get("/api/v1/admin/rounds/{roundId}/questions", "not-a-uuid")
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        verifyNoInteractions(questionService);
    }

    // --------------------------------------------------------------- POST create

    @Test
    void createRoundQuestion_activeAdmin_returns201AndRoundBoundInput() throws Exception {
        stubActiveAdmin();
        Question created = question(QUESTION_ID, ROUND_ID, QuestionStatus.DRAFT);
        when(questionService.createQuestion(any(QuestionInput.class), any(AdminUser.class))).thenReturn(created);
        AdminQuestionView view = adminQuestion(QUESTION_ID, ROUND_ID, true);
        when(questionService.getAdminQuestion(QUESTION_ID)).thenReturn(view);

        QuestionInput body = validInput(UUID.randomUUID(), QuestionDifficulty.EASY, 100); // conflicting body round id
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(QUESTION_ID.toString()))
                .andExpect(jsonPath("$.roundId").value(ROUND_ID.toString()))
                .andExpect(jsonPath("$.options[0].isCorrect").value(true));

        ArgumentCaptor<QuestionInput> captor = ArgumentCaptor.forClass(QuestionInput.class);
        verify(questionService).createQuestion(captor.capture(), any(AdminUser.class));
        QuestionInput sent = captor.getValue();
        assertThat(sent.roundId()).isEqualTo(ROUND_ID);          // path round id wins
        assertThat(sent.questionScope()).isEqualTo(QuestionScope.MAIN);
        assertThat(sent.questionText()).isEqualTo("What is 2 + 2?");
        assertThat(sent.options()).hasSize(4);
        assertThat(sent.options().stream().filter(QuestionInput.QuestionOptionInput::isCorrect).count()).isEqualTo(1);
    }

    @Test
    void createRoundQuestion_validationError_returns400() throws Exception {
        stubActiveAdmin();
        when(questionService.createQuestion(any(QuestionInput.class), any(AdminUser.class)))
                .thenThrow(new IllegalArgumentException("MAIN EASY question must have 100 points"));

        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100)))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void createRoundQuestion_roundNotFound_returns404() throws Exception {
        stubActiveAdmin();
        when(questionService.createQuestion(any(QuestionInput.class), any(AdminUser.class)))
                .thenThrow(new IllegalArgumentException("Round not found: " + ROUND_ID));

        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100)))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void createRoundQuestion_invalidLifecycle_returns409() throws Exception {
        stubActiveAdmin();
        when(questionService.createQuestion(any(QuestionInput.class), any(AdminUser.class)))
                .thenThrow(new IllegalStateException("Super Over question bank cannot exceed 5 active questions"));

        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100)))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void createRoundQuestion_superOverScopeOnRoundEndpoint_returns400() throws Exception {
        stubActiveAdmin();
        when(questionService.createQuestion(any(QuestionInput.class), any(AdminUser.class)))
                .thenThrow(new IllegalArgumentException("SUPER_OVER questions must not reference a roundId"));

        QuestionInput input = new QuestionInput(
                ROUND_ID, QuestionScope.SUPER_OVER, "Hard SO?", ContentFormat.PLAIN_TEXT, null, null,
                QuestionDifficulty.HARD, 0, validOptions());
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(input))
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createRoundQuestion_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100)))
                        .with(csrf()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void createRoundQuestion_teamRole_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100)))
                        .with(user("team1").roles("TEAM"))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void createRoundQuestion_withoutCsrf_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100)))
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService);
    }

    // --------------------------------------------------------------- malformed input (400, never 500)

    @Test
    void createRoundQuestion_emptyJsonObject_returns400() throws Exception {
        expectMalformed("{}");
    }

    @Test
    void createRoundQuestion_malformedJson_returns400() throws Exception {
        expectMalformed("{ not valid json ");
    }

    @Test
    void createRoundQuestion_emptyBody_returns400() throws Exception {
        expectMalformed("");
    }

    @Test
    void createRoundQuestion_nullJson_returns400() throws Exception {
        expectMalformed("null");
    }

    @Test
    void createRoundQuestion_missingRequiredFields_returns400() throws Exception {
        // valid shape minus one required field at a time
        for (String missing : List.of("questionScope", "questionText", "contentFormat", "difficulty", "points", "options")) {
            String json = objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100));
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> map = objectMapper.readValue(json, java.util.LinkedHashMap.class);
            map.remove(missing);
            expectMalformed(objectMapper.writeValueAsString(map));
        }
    }

    @Test
    void createRoundQuestion_blankQuestionText_returns400() throws Exception {
        QuestionInput input = new QuestionInput(
                ROUND_ID, QuestionScope.MAIN, "   ", ContentFormat.PLAIN_TEXT, null, null,
                QuestionDifficulty.EASY, 100, validOptions());
        expectMalformed(objectMapper.writeValueAsString(input));
    }

    @Test
    void createRoundQuestion_nullQuestionText_returns400() throws Exception {
        QuestionInput input = new QuestionInput(
                ROUND_ID, QuestionScope.MAIN, null, ContentFormat.PLAIN_TEXT, null, null,
                QuestionDifficulty.EASY, 100, validOptions());
        expectMalformed(objectMapper.writeValueAsString(input));
    }

    @Test
    void createRoundQuestion_invalidEnumValues_returns400() throws Exception {
        expectMalformed("""
                {"questionScope":"NOT_A_SCOPE","questionText":"x","contentFormat":"PLAIN_TEXT",
                 "difficulty":"EASY","points":100,"options":[]}""");
        expectMalformed("""
                {"questionScope":"MAIN","questionText":"x","contentFormat":"NOT_A_FORMAT",
                 "difficulty":"EASY","points":100,"options":[]}""");
        expectMalformed("""
                {"questionScope":"MAIN","questionText":"x","contentFormat":"PLAIN_TEXT",
                 "difficulty":"NOT_A_DIFFICULTY","points":100,"options":[]}""");
        expectMalformed(objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100))
                .replace("\"optionLabel\":\"A\"", "\"optionLabel\":\"Z\""));
    }

    @Test
    void createRoundQuestion_wrongPointsType_returns400() throws Exception {
        expectMalformed(objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100))
                .replace("\"points\":100", "\"points\":\"abc\""));
        expectMalformed(objectMapper.writeValueAsString(validInput(ROUND_ID, QuestionDifficulty.EASY, 100))
                .replace("\"points\":100", "\"points\":null"));
    }

    @Test
    void createRoundQuestion_wrongOptionCount_returns400() throws Exception {
        QuestionInput three = new QuestionInput(
                ROUND_ID, QuestionScope.MAIN, "What is 2 + 2?", ContentFormat.PLAIN_TEXT, null, null,
                QuestionDifficulty.EASY, 100, validOptions().subList(0, 3));
        expectMalformed(objectMapper.writeValueAsString(three));

        List<QuestionInput.QuestionOptionInput> five = new ArrayList<>(validOptions());
        five.add(new QuestionInput.QuestionOptionInput(OptionLabel.D, "8", ContentFormat.PLAIN_TEXT, null, null, false));
        // reuse D label but count check fires first; content irrelevant
        QuestionInput tooMany = new QuestionInput(
                ROUND_ID, QuestionScope.MAIN, "What is 2 + 2?", ContentFormat.PLAIN_TEXT, null, null,
                QuestionDifficulty.EASY, 100, five);
        expectMalformed(objectMapper.writeValueAsString(tooMany));
    }

    @Test
    void createRoundQuestion_nestedOptionMalformed_returns400() throws Exception {
        expectMalformed(validOptionJson("\"optionLabel\":\"A\",\"optionText\":\"\",\"contentFormat\":\"PLAIN_TEXT\",\"isCorrect\":true"));
        expectMalformed(validOptionJson("\"optionLabel\":\"A\",\"optionText\":null,\"contentFormat\":\"PLAIN_TEXT\",\"isCorrect\":true"));
        expectMalformed(validOptionJson("\"optionLabel\":\"A\",\"optionText\":\"4\",\"contentFormat\":null,\"isCorrect\":true"));
        expectMalformed(validOptionJson("\"optionLabel\":null,\"optionText\":\"4\",\"contentFormat\":\"PLAIN_TEXT\",\"isCorrect\":true"));
        expectMalformed(validOptionJson("\"optionText\":\"4\",\"contentFormat\":\"PLAIN_TEXT\",\"isCorrect\":true")); // missing label
    }

    private static String validOptionJson(String firstOptionFields) {
        return """
                {"questionScope":"MAIN","questionText":"What is 2 + 2?","contentFormat":"PLAIN_TEXT",
                 "difficulty":"EASY","points":100,"options":[
                   {%s},
                   {"optionLabel":"B","optionText":"5","contentFormat":"PLAIN_TEXT","isCorrect":false},
                   {"optionLabel":"C","optionText":"6","contentFormat":"PLAIN_TEXT","isCorrect":false},
                   {"optionLabel":"D","optionText":"7","contentFormat":"PLAIN_TEXT","isCorrect":false}
                 ]}""".formatted(firstOptionFields);
    }

    @Test
    void createRoundQuestion_optionsContainingNullElement_returns400Not500() throws Exception {
        expectMalformed("""
                {"questionScope":"MAIN","questionText":"What is 2 + 2?","contentFormat":"PLAIN_TEXT",
                 "difficulty":"EASY","points":100,"options":[
                   null,
                   {"optionLabel":"B","optionText":"5","contentFormat":"PLAIN_TEXT","isCorrect":false},
                   {"optionLabel":"C","optionText":"6","contentFormat":"PLAIN_TEXT","isCorrect":false},
                   {"optionLabel":"D","optionText":"7","contentFormat":"PLAIN_TEXT","isCorrect":false}
                 ]}""");
    }

    @Test
    void createRoundQuestion_optionsNotAnArray_returns400() throws Exception {
        expectMalformed("""
                {"questionScope":"MAIN","questionText":"What is 2 + 2?","contentFormat":"PLAIN_TEXT",
                 "difficulty":"EASY","points":100,"options":"nope"}""");
    }

    // --------------------------------------------------------------- validate-questions

    @Test
    void validateQuestions_activeAdmin_returnsValidationResult() throws Exception {
        stubActiveAdmin();
        when(questionService.validateRoundQuestions(ROUND_ID))
                .thenReturn(new QuestionValidationResult(ROUND_ID, true, List.of()));

        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/validate-questions", ROUND_ID)
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roundId").value(ROUND_ID.toString()))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.errors").isArray())
                .andExpect(jsonPath("$.errors").isEmpty());

        verify(questionService).validateRoundQuestions(ROUND_ID);
    }

    @Test
    void validateQuestions_invalidRoundContent_returnsValidFalseWithErrors() throws Exception {
        stubActiveAdmin();
        when(questionService.validateRoundQuestions(ROUND_ID))
                .thenReturn(new QuestionValidationResult(ROUND_ID, false, List.of(
                        "Main round must have exactly 9 READY questions (found 8)",
                        "Main round must have 3 EASY, 3 MEDIUM, and 3 HARD READY questions (found 3 EASY, 3 MEDIUM, 2 HARD)"
                )));

        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/validate-questions", ROUND_ID)
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errors").isArray())
                .andExpect(jsonPath("$.errors.length()").value(2));
    }

    @Test
    void validateQuestions_roundNotFound_returns404() throws Exception {
        stubActiveAdmin();
        when(questionService.validateRoundQuestions(ROUND_ID))
                .thenThrow(new IllegalArgumentException("Round not found: " + ROUND_ID));

        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/validate-questions", ROUND_ID)
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void validateQuestions_malformedRoundId_returns400() throws Exception {
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/validate-questions", "not-a-uuid")
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        verifyNoInteractions(questionService);
    }

    @Test
    void validateQuestions_unauthenticated_returns401() throws Exception {
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/validate-questions", ROUND_ID)
                        .with(csrf()))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void validateQuestions_teamRole_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/validate-questions", ROUND_ID)
                        .with(user("team1").roles("TEAM"))
                        .with(csrf()))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService, adminUserRepository);
    }

    @Test
    void validateQuestions_withoutCsrf_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/validate-questions", ROUND_ID)
                        .with(adminAuthentication(principal(ADMIN_ID))))
                .andExpect(status().isForbidden());

        verifyNoInteractions(questionService);
    }

    // --------------------------------------------------------------- helpers

    private void expectMalformed(String json) throws Exception {
        stubActiveAdmin();
        mockMvc.perform(post("/api/v1/admin/rounds/{roundId}/questions", ROUND_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json == null ? "" : json)
                        .with(adminAuthentication(principal(ADMIN_ID)))
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(questionService);
        org.mockito.Mockito.reset(questionService);
        org.mockito.Mockito.reset(adminUserRepository);
    }

    private static QuestionInput validInput(UUID roundId, QuestionDifficulty difficulty, int points) {
        return new QuestionInput(
                roundId, QuestionScope.MAIN, "What is 2 + 2?", ContentFormat.PLAIN_TEXT, null, null,
                difficulty, points, validOptions()
        );
    }

    private static List<QuestionInput.QuestionOptionInput> validOptions() {
        return List.of(
                new QuestionInput.QuestionOptionInput(OptionLabel.A, "4", ContentFormat.PLAIN_TEXT, null, null, true),
                new QuestionInput.QuestionOptionInput(OptionLabel.B, "5", ContentFormat.PLAIN_TEXT, null, null, false),
                new QuestionInput.QuestionOptionInput(OptionLabel.C, "6", ContentFormat.PLAIN_TEXT, null, null, false),
                new QuestionInput.QuestionOptionInput(OptionLabel.D, "7", ContentFormat.PLAIN_TEXT, null, null, false)
        );
    }

    private static AdminQuestionView adminQuestion(UUID id, UUID roundId, boolean includeKeys) {
        List<AdminQuestionView.AdminQuestionOptionView> options = List.of(
                new AdminQuestionView.AdminQuestionOptionView(UUID.randomUUID(), OptionLabel.A, "4", ContentFormat.PLAIN_TEXT, null, null, includeKeys),
                new AdminQuestionView.AdminQuestionOptionView(UUID.randomUUID(), OptionLabel.B, "5", ContentFormat.PLAIN_TEXT, null, null, false),
                new AdminQuestionView.AdminQuestionOptionView(UUID.randomUUID(), OptionLabel.C, "6", ContentFormat.PLAIN_TEXT, null, null, false),
                new AdminQuestionView.AdminQuestionOptionView(UUID.randomUUID(), OptionLabel.D, "7", ContentFormat.PLAIN_TEXT, null, null, false)
        );
        return new AdminQuestionView(
                id, roundId, QuestionScope.MAIN, "What is 2 + 2?", null, ContentFormat.PLAIN_TEXT, null, null,
                QuestionDifficulty.EASY, 100, QuestionStatus.DRAFT,
                Instant.parse("2027-01-15T08:00:00Z"), Instant.parse("2027-01-15T08:00:00Z"), options
        );
    }

    private static Question question(UUID id, UUID roundId, QuestionStatus status) {
        Round round = mock(Round.class);
        when(round.getId()).thenReturn(roundId);
        Question q = new Question();
        ReflectionTestUtils.setField(q, "id", id);
        q.setRound(round);
        q.setQuestionScope(QuestionScope.MAIN);
        q.setQuestionText("What is 2 + 2?");
        q.setContentFormat(ContentFormat.PLAIN_TEXT);
        q.setDifficulty(QuestionDifficulty.EASY);
        q.setPoints(100);
        q.setStatus(status);
        q.setCreatedAt(Instant.parse("2027-01-15T08:00:00Z"));
        q.setUpdatedAt(Instant.parse("2027-01-15T08:00:00Z"));
        return q;
    }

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
}
