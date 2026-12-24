package com.mathverse.unit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mathverse.common.ApiExceptionHandler;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ConflictException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.RateLimitExceededException;
import com.mathverse.common.ResourceNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 7: one {@code ApiError} shape, accurate statuses, and no internal /
 * sensitive leakage. Focused on fixes made in Phase 7; existing contracts are
 * otherwise unchanged.
 */
class Phase7ErrorHandlingTest {

    private static final Set<String> API_ERROR_FIELDS =
            Set.of("timestamp", "status", "code", "message", "path", "details");

    private static final String[] SENSITIVE_FRAGMENTS = {
            "password", "secret", "token", "answerKey", "answer_key", "isCorrect", "is_correct",
            "SQL", "SQLSTATE", "SELECT", "INSERT", "UPDATE", "DELETE", "FROM", "WHERE",
            "org.postgresql", "java.lang", "com.mathverse", "stackTrace", "stack trace",
            "Caused by", "Exception", "trace"
    };

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ProbeController())
            .setControllerAdvice(new ApiExceptionHandler())
            .build();

    // ---------------- Unified ApiError contract + statuses ----------------

    @Test
    void validationFailure_returns400_invalidRequest_apiError_withSafeDetails() throws Exception {
        MvcResult result = mockMvc.perform(post("/probe/validated")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"   ","id":null,"points":-3,"rejectedSecret":"must-not-echo"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("Invalid request"))
                .andExpect(jsonPath("$.path").value("/probe/validated"))
                .andExpect(jsonPath("$.details").isArray())
                .andExpect(jsonPath("$.details").isNotEmpty())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertApiErrorShape(body, 400, "INVALID_REQUEST", "/probe/validated");
        String rendered = result.getResponse().getContentAsString();
        assertThat(rendered).doesNotContain("must-not-echo");
        for (JsonNode detail : body.get("details")) {
            java.util.Set<String> detailFields = new java.util.HashSet<>();
            detail.fieldNames().forEachRemaining(detailFields::add);
            assertThat(detailFields).isSubsetOf(Set.of("field", "message", "rowNumber"));
            assertThat(detail.get("field").asText()).isNotBlank();
            assertThat(detail.get("message").asText()).isNotBlank();
            assertThat(detail.get("message").asText()).doesNotContain("must-not-echo");
        }
    }

    @Test
    void malformedJson_returns400_invalidRequest_apiError_withoutParserDetails() throws Exception {
        MvcResult result = mockMvc.perform(post("/probe/validated")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\",\"id\":\"not-a-uuid\",\"points\":\"SECRET-SQL-password\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.message").value("Invalid request"))
                .andExpect(jsonPath("$.details").isEmpty())
                .andReturn();

        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertApiErrorShape(body, 400, "INVALID_REQUEST", "/probe/validated");
        assertNoSensitiveOrInternalDetails(result.getResponse().getContentAsString());
        assertThat(result.getResponse().getContentAsString()).doesNotContain("not-a-uuid");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("SECRET-SQL-password");
    }

    @Test
    void invalidRequest_returns400_invalidRequest_apiError() throws Exception {
        assertProblemGet("/probe/invalid-request", 400, "INVALID_REQUEST");
    }

    @Test
    void resourceNotFound_returns404_notFound_apiError_withoutEchoingInternalMessage() throws Exception {
        MvcResult result = assertProblemGet("/probe/not-found", 404, "NOT_FOUND");
        String rendered = result.getResponse().getContentAsString();
        assertThat(rendered).doesNotContain("INTERNAL_SQL_DETAIL");
        assertThat(rendered).doesNotContain("password_hash");
        assertNoSensitiveOrInternalDetails(rendered);
    }

    @Test
    void unauthorized_returns401_authenticationRequired_apiError() throws Exception {
        assertProblemGet("/probe/unauthorized", 401, "AUTHENTICATION_REQUIRED");
    }

    @Test
    void forbidden_returns403_forbiddenOperation_apiError() throws Exception {
        // ForbiddenOperationException carries the stable code FORBIDDEN_OPERATION
        // (API Specification §16), not the generic framework FORBIDDEN code.
        assertProblemGet("/probe/forbidden", 403, "FORBIDDEN_OPERATION");
    }

    @Test
    void businessRuleConflict_returns409_conflict_apiError() throws Exception {
        assertProblemGet("/probe/conflict", 409, "CONFLICT");
    }

    @Test
    void invalidStateTransition_returns409_invalidStateTransition_apiError() throws Exception {
        assertProblemGet("/probe/invalid-state", 409, "INVALID_STATE_TRANSITION");
    }

    @Test
    void rateLimit_returns429_rateLimitExceeded_apiError() throws Exception {
        assertProblemGet("/probe/rate-limit", 429, "RATE_LIMIT_EXCEEDED");
    }

    @Test
    void unsupportedMediaType_returns415_apiError() throws Exception {
        assertProblemGet("/probe/unsupported-media-type", 415, "UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void responseStatusException_rendersApiError_withoutReasonLeak() throws Exception {
        MvcResult result = assertProblemGet("/probe/response-status", 404, "NOT_FOUND");
        assertThat(result.getResponse().getContentAsString())
                .doesNotContain("INTERNAL_REASON_WITH_PASSWORD_SQL_STACK");
    }

    // ---------------- Accidental-500 regression ----------------

    @Test
    void unexpectedException_returns500_genericApiError_noSensitiveOrInternalDetails() throws Exception {
        MvcResult result = assertProblemGet("/probe/unexpected", 500, "INTERNAL_ERROR");
        String rendered = result.getResponse().getContentAsString();
        JsonNode body = objectMapper.readTree(rendered);

        assertApiErrorShape(body, 500, "INTERNAL_ERROR", "/probe/unexpected");
        assertThat(body.get("message").asText()).isEqualTo("An unexpected error occurred");
        assertNoSensitiveOrInternalDetails(rendered);
        assertThat(rendered).doesNotContain("INTERNAL_SENSITIVE_MESSAGE");
        assertThat(rendered).doesNotContain("org.postgresql");
        assertThat(rendered).doesNotContain("at com.mathverse");
    }

    @Test
    void unexpectedException_responseContainsNoAnswerKeysOrCredentialsEvenWhenExceptionCarriesThem() throws Exception {
        MvcResult result = assertProblemGet("/probe/unexpected-sensitive", 500, "INTERNAL_ERROR");
        String rendered = result.getResponse().getContentAsString();
        assertNoSensitiveOrInternalDetails(rendered);
        assertThat(rendered)
                .doesNotContain("CORRECT-OPTION-ID")
                .doesNotContain("isCorrect=true")
                .doesNotContain("is_correct=true")
                .doesNotContain("team-password")
                .doesNotContain("session-cookie")
                .doesNotContain("CSRF-token");
    }

    // ---------------- QuestionService accidental-500 regressions ----------------

    @Test
    void explicitApiProblemTypes_areClientErrors_not500() {
        // Contract regression anchor for Phase 7 conversions in QuestionService:
        // invalid input -> 400; missing -> 404; state/conflict -> 409; not 500.
        assertApiProblem(new InvalidRequestException("safe"), 400, "INVALID_REQUEST");
        assertApiProblem(new ResourceNotFoundException("safe"), 404, "NOT_FOUND");
        assertApiProblem(new InvalidStateTransitionException("safe"), 409, "INVALID_STATE_TRANSITION");
        assertApiProblem(new ConflictException("safe"), 409, "CONFLICT");
    }

    // ---------------- helpers ----------------

    private MvcResult assertProblemGet(String path, int statusCode, String code) throws Exception {
        MvcResult result = mockMvc.perform(get(path))
                .andExpect(status().is(statusCode))
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        assertApiErrorShape(body, statusCode, code, path);
        return result;
    }

    private static void assertApiErrorShape(JsonNode body, int statusCode, String code, String path) {
        assertThat(body.isObject()).isTrue();
        java.util.Set<String> actualFields = new java.util.HashSet<>();
        body.fieldNames().forEachRemaining(actualFields::add);
        assertThat(actualFields).isEqualTo(API_ERROR_FIELDS);
        assertThat(body.get("timestamp").asText()).isNotBlank();
        assertThat(body.get("status").asInt()).isEqualTo(statusCode);
        assertThat(body.get("code").asText()).isEqualTo(code);
        assertThat(body.get("message").asText()).isNotBlank();
        assertThat(body.get("path").asText()).isEqualTo(path);
        assertThat(body.get("details").isArray()).isTrue();
    }

    private static void assertNoSensitiveOrInternalDetails(String rendered) {
        for (String fragment : SENSITIVE_FRAGMENTS) {
            // "password"/"token"/etc must not appear anywhere in an error body;
            // fixed message "Authentication required" etc contains no such text.
            assertThat(rendered).doesNotContain(fragment);
        }
    }

    private static void assertApiProblem(
            com.mathverse.common.ApiProblem problem, int status, String code) {
        assertThat(problem.status().value()).isEqualTo(status);
        assertThat(problem.code()).isEqualTo(code);
    }

    @RestController
    @RequestMapping("/probe")
    static class ProbeController {

        @GetMapping("/invalid-request")
        void invalidRequest() {
            throw new InvalidRequestException("safe validation failure");
        }

        @GetMapping("/not-found")
        void notFound() {
            throw new ResourceNotFoundException("INTERNAL_SQL_DETAIL password_hash SELECT * FROM teams");
        }

        @GetMapping("/unauthorized")
        void unauthorized() {
            throw new AuthenticationRequiredException("session detail");
        }

        @GetMapping("/forbidden")
        void forbidden() {
            throw new ForbiddenOperationException("role detail");
        }

        @GetMapping("/conflict")
        void conflict() {
            throw new ConflictException("internal conflicting value");
        }

        @GetMapping("/invalid-state")
        void invalidState() {
            throw new InvalidStateTransitionException("internal transition detail");
        }

        @GetMapping("/rate-limit")
        void rateLimit() {
            throw new RateLimitExceededException("caller detail");
        }

        @GetMapping("/unsupported-media-type")
        void unsupportedMediaType() throws HttpMediaTypeNotSupportedException {
            throw new HttpMediaTypeNotSupportedException("internal content type detail");
        }

        @GetMapping("/response-status")
        void responseStatus() {
            throw new ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND,
                    "INTERNAL_REASON_WITH_PASSWORD_SQL_STACK");
        }

        @GetMapping("/unexpected")
        void unexpected() {
            throw new RuntimeException(
                    "INTERNAL_SENSITIVE_MESSAGE SQL SELECT password answerKey stack trace org.postgresql");
        }

        @GetMapping("/unexpected-sensitive")
        void unexpectedSensitive() {
            throw new IllegalStateException(
                    "CORRECT-OPTION-ID isCorrect=true is_correct=true team-password session-cookie CSRF-token");
        }

        @PostMapping(value = "/validated", consumes = MediaType.APPLICATION_JSON_VALUE)
        void validated(@Valid @RequestBody ValidatedRequest request) {
        }
    }

    record ValidatedRequest(
            @NotBlank String name,
            @NotNull UUID id,
            @Positive int points
    ) {
    }
}
