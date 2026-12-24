package com.mathverse.unit;

import com.mathverse.common.ApiExceptionHandler;
import com.mathverse.common.AuthenticationRequiredException;
import com.mathverse.common.ConflictException;
import com.mathverse.common.ForbiddenOperationException;
import com.mathverse.common.InvalidPreviewTokenException;
import com.mathverse.common.InvalidRequestException;
import com.mathverse.common.InvalidStateTransitionException;
import com.mathverse.common.ResourceNotFoundException;
import com.mathverse.common.ServiceUnavailableException;
import com.mathverse.team.CsvRowError;
import com.mathverse.team.CsvValidationException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();
    private final MockHttpServletRequest request =
            new MockHttpServletRequest("GET", "/api/v1/admin/teams");

    @Test
    void expectedApiProblemsMapToExplicitStatusesAndStableCodes() {
        assertProblem(new InvalidRequestException("bad input"),
                HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        assertProblem(new ResourceNotFoundException("missing"),
                HttpStatus.NOT_FOUND, "NOT_FOUND");
        assertProblem(new AuthenticationRequiredException("missing"),
                HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        assertProblem(new ForbiddenOperationException("inactive"),
                HttpStatus.FORBIDDEN, "FORBIDDEN_OPERATION");
        assertProblem(new ConflictException("duplicate"),
                HttpStatus.CONFLICT, "CONFLICT");
        assertProblem(new InvalidPreviewTokenException("token"),
                HttpStatus.BAD_REQUEST, "INVALID_PREVIEW_TOKEN");
        assertProblem(new ServiceUnavailableException(),
                HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
    }

    @Test
    void invalidStateTransitionKeepsGenericContractButReturnsSafeRejectionReason() {
        ResponseEntity<ApiExceptionHandler.ApiError> response = handler.handleApiProblem(
                new InvalidStateTransitionException("Previous round 3 must be RESULTS_PUBLISHED before round 4 can start"),
                request);

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody().code()).isEqualTo("INVALID_STATE_TRANSITION");
        assertThat(response.getBody().message()).isEqualTo("The requested state transition is not allowed");
        assertThat(response.getBody().details()).hasSize(1);
        assertThat(response.getBody().details().get(0).field()).isEqualTo("reason");
        assertThat(response.getBody().details().get(0).message())
                .isEqualTo("Previous round 3 must be RESULTS_PUBLISHED before round 4 can start");
    }

    @Test
    void notFoundResponseDoesNotEchoInternalExceptionMessage() {
        ResponseEntity<ApiExceptionHandler.ApiError> response = handler.handleApiProblem(
                new ResourceNotFoundException("Team not found: 123e4567-e89b-12d3-a456-426614174000"),
                request);

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).isEqualTo("Resource not found");
        assertThat(response.getBody().message()).doesNotContain("123e4567");
    }

    @Test
    void csvValidationErrorsExposePhysicalRowNumbersIncludingNullForFileErrors() {
        CsvValidationException exception = new CsvValidationException(List.of(
                new CsvRowError(null, "file", "CSV file must not be empty"),
                new CsvRowError(1, "header", "bad header"),
                new CsvRowError(3, "team_name", "blank")));

        ResponseEntity<ApiExceptionHandler.ApiError> response =
                handler.handleCsvValidation(exception, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().details()).hasSize(3);
        assertThat(response.getBody().details().get(0).rowNumber()).isNull();
        assertThat(response.getBody().details().get(1).rowNumber()).isEqualTo(1);
        assertThat(response.getBody().details().get(2).rowNumber()).isEqualTo(3);
    }

    @Test
    void submissionUniqueConstraintViolation_mapsToConflictAfterRollback() {
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
                "could not execute statement",
                new ConstraintViolationException(
                        "could not execute statement",
                        new SQLException("duplicate key", "23505"),
                        "uq_submissions_team_question_competition"));

        ResponseEntity<ApiExceptionHandler.ApiError> response =
                handler.handleDataIntegrityViolation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(409);
        assertThat(response.getBody().code()).isEqualTo("CONFLICT");
        assertThat(response.getBody().message()).isEqualTo("The request conflicts with existing data");
        assertThat(response.getBody().details()).isEmpty();
    }

    @Test
    void submissionUniqueConstraintViolation_detectedFromSqlStateAndMessage_mapsToConflict() {
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
                "could not execute statement",
                new SQLException(
                        "ERROR: duplicate key value violates unique constraint \"uq_submissions_team_question_competition\"",
                        "23505"));

        ResponseEntity<ApiExceptionHandler.ApiError> response =
                handler.handleDataIntegrityViolation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("CONFLICT");
    }

    @Test
    void unrelatedUniqueConstraintViolation_isNotMisclassifiedAsConflict() {
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
                "could not execute statement",
                new ConstraintViolationException(
                        "could not execute statement",
                        new SQLException("duplicate key", "23505"),
                        "uq_teams_team_login_id"));

        ResponseEntity<ApiExceptionHandler.ApiError> response =
                handler.handleDataIntegrityViolation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(500);
        assertThat(response.getBody().code()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.getBody().message()).isEqualTo("An unexpected error occurred");
        assertThat(response.getBody().details()).isEmpty();
    }

    @Test
    void nonConstraintDataIntegrityViolation_isNotMisclassifiedAsConflict() {
        DataIntegrityViolationException ex = new DataIntegrityViolationException(
                "not-null violation", new SQLException("null value", "23502"));

        ResponseEntity<ApiExceptionHandler.ApiError> response =
                handler.handleDataIntegrityViolation(ex, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("INTERNAL_ERROR");
    }

    private void assertProblem(RuntimeException exception, HttpStatus status, String code) {
        ResponseEntity<ApiExceptionHandler.ApiError> response =
                handler.handleApiProblem(exception, request);

        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(status.value());
        assertThat(response.getBody().code()).isEqualTo(code);
        assertThat(response.getBody().path()).isEqualTo("/api/v1/admin/teams");
        assertThat(response.getBody().details()).isEmpty();
    }
}
