package com.mathverse.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.mathverse.team.CsvValidationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLException;
import java.util.Locale;
import java.util.Set;

import java.time.Instant;
import java.util.List;

/**
 * Renders the API Specification §16 error contract for controller-originated errors.
 *
 * <pre>{"timestamp","status","code","message","path","details"}</pre>
 *
 * <p>Messages are fixed or sanitized client-input messages — exception details, stack
 * traces, SQL state, constraint names, tokens, and supplied credentials are never echoed.
 * Every error — controller-originated, framework-level (401/403/404/415/…), validation,
 * malformed input, or unexpected failure — uses this same {@code ApiError} shape.
 *
 * <p>Unexpected programming/database failures remain HTTP 500 but are rendered as a
 * generic body; nothing internal is exposed. A server-side log line records only the
 * exception class name and request path — never the exception message, which may carry
 * sensitive data. Spring Security filter-level 401/403 responses are rendered in the
 * same shape by {@code SecurityConfig}; Spring Security / framework exceptions that
 * reach MVC are mapped here.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private static final String INVALID_REQUEST_MESSAGE = "Invalid request";
    private static final String INVALID_CREDENTIALS_MESSAGE = "Invalid credentials";
    private static final String INVALID_CSV_MESSAGE = "Invalid CSV file";
    private static final String UNEXPECTED_ERROR_MESSAGE = "An unexpected error occurred";
    private static final String RESOURCE_NOT_FOUND_MESSAGE = "Resource not found";
    private static final String AUTHENTICATION_REQUIRED_MESSAGE = "Authentication required";
    private static final String FORBIDDEN_MESSAGE = "Access denied";
    private static final String UNSUPPORTED_MEDIA_TYPE_MESSAGE = "Unsupported content type";
    private static final String METHOD_NOT_ALLOWED_MESSAGE = "Method not allowed";
    private static final String INTERNAL_ERROR_CODE = "INTERNAL_ERROR";
    private static final Set<String> SUBMISSION_UNIQUE_CONSTRAINTS = Set.of(
            "uq_submissions_team_question_competition");

    @ExceptionHandler(CompetitionNotAvailableException.class)
    public ResponseEntity<ApiError> handleCompetitionNotAvailable(
            CompetitionNotAvailableException ex, HttpServletRequest request) {
        // Team's competition was deleted/unavailable. Clear the invalid team session
        // so the client cannot keep using a stale authenticated session.
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // Session was already invalidated.
            }
        }
        return error(ex.status(), ex.code(), ex.publicMessage(), request, List.of());
    }

    @ExceptionHandler({
            InvalidRequestException.class,
            ResourceNotFoundException.class,
            ForbiddenOperationException.class,
            AuthenticationRequiredException.class,
            ConflictException.class,
            InvalidStateTransitionException.class,
            InvalidPreviewTokenException.class,
            RateLimitExceededException.class,
            ServiceUnavailableException.class,
            AccountInactiveException.class
    })
    public ResponseEntity<ApiError> handleApiProblem(RuntimeException ex, HttpServletRequest request) {
        ApiProblem problem = (ApiProblem) ex;
        List<ApiError.Detail> details = List.of();
        if (ex instanceof InvalidStateTransitionException stateTransition) {
            String reason = safeStateTransitionReason(stateTransition.getMessage());
            details = List.of(new ApiError.Detail("reason", reason));
            LOG.info("Rejected state transition on {}: {}", request.getRequestURI(), reason);
        }
        return error(problem.status(), problem.code(), problem.publicMessage(), request, details);
    }

    private static String safeStateTransitionReason(String message) {
        if (message == null || message.isBlank()) {
            return problemFallbackMessage();
        }
        // State-transition exceptions are constructed by the service with fixed,
        // non-sensitive rule messages; never echo exception causes or database detail.
        return message.trim();
    }

    private static String problemFallbackMessage() {
        return "The requested state transition is not allowed";
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidationFailure(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<ApiError.Detail> details = ex.getBindingResult().getFieldErrors().stream()
                .map(fieldError -> new ApiError.Detail(fieldError.getField(), fieldError.getDefaultMessage()))
                .toList();
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", INVALID_REQUEST_MESSAGE, request, details);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiError> handleMethodValidationFailure(
            HandlerMethodValidationException ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", INVALID_REQUEST_MESSAGE, request, List.of());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadableBody(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", INVALID_REQUEST_MESSAGE, request, List.of());
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<ApiError> handleBadCredentials(
            BadCredentialsException ex, HttpServletRequest request) {
        // Fixed body for EVERY failure cause (unknown user, wrong password, INACTIVE,
        // LOCKED): no username, status, or password-correctness signal may leak.
        return error(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", INVALID_CREDENTIALS_MESSAGE, request, List.of());
    }

    @ExceptionHandler(CsvValidationException.class)
    public ResponseEntity<ApiError> handleCsvValidation(
            CsvValidationException ex, HttpServletRequest request) {
        List<ApiError.Detail> details = ex.getErrors().stream()
                .map(error -> new ApiError.Detail(error.field(), error.message(), error.rowNumber()))
                .toList();
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", INVALID_CSV_MESSAGE, request, details);
    }

    @ExceptionHandler({
            MissingServletRequestPartException.class,
            MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class,
            MultipartException.class
    })
    public ResponseEntity<ApiError> handleMalformedRequest(Exception ex, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", INVALID_REQUEST_MESSAGE, request, List.of());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handleUploadTooLarge(
            MaxUploadSizeExceededException ex, HttpServletRequest request) {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE",
                "Uploaded file is too large", request, List.of());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataIntegrityViolation(
            DataIntegrityViolationException ex, HttpServletRequest request) {
        if (isSubmissionUniqueViolation(ex)) {
            // The transaction has already rolled back before this MVC handler runs.
            // Translate only the authoritative submission unique-constraint race to 409.
            return error(HttpStatus.CONFLICT, "CONFLICT", "The request conflicts with existing data", request, List.of());
        }
        // Server-side diagnostic only: class + path. Never the exception message/cause chain.
        LOG.error("Unhandled data integrity violation processing {}: {}", request.getRequestURI(), ex.getClass().getName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR_CODE,
                UNEXPECTED_ERROR_MESSAGE, request, List.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> handleUnsupportedMediaType(
            HttpMediaTypeNotSupportedException ex, HttpServletRequest request) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                UNSUPPORTED_MEDIA_TYPE_MESSAGE, request, List.of());
    }

    // ---------------- Framework-level status exceptions ----------------

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNoResourceFound(
            NoResourceFoundException ex, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", RESOURCE_NOT_FOUND_MESSAGE, request, List.of());
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<ApiError> handleNoHandlerFound(
            NoHandlerFoundException ex, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", RESOURCE_NOT_FOUND_MESSAGE, request, List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED",
                METHOD_NOT_ALLOWED_MESSAGE, request, List.of());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiError> handleResponseStatus(
            ResponseStatusException ex, HttpServletRequest request) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) {
            return error(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR_CODE,
                    UNEXPECTED_ERROR_MESSAGE, request, List.of());
        }
        String code = switch (status) {
            case BAD_REQUEST -> "INVALID_REQUEST";
            case UNAUTHORIZED -> "AUTHENTICATION_REQUIRED";
            case FORBIDDEN -> "FORBIDDEN";
            case NOT_FOUND -> "NOT_FOUND";
            case CONFLICT -> "CONFLICT";
            case PAYLOAD_TOO_LARGE -> "PAYLOAD_TOO_LARGE";
            case UNSUPPORTED_MEDIA_TYPE -> "UNSUPPORTED_MEDIA_TYPE";
            case TOO_MANY_REQUESTS -> "RATE_LIMIT_EXCEEDED";
            case INTERNAL_SERVER_ERROR -> INTERNAL_ERROR_CODE;
            case SERVICE_UNAVAILABLE -> "SERVICE_UNAVAILABLE";
            default -> status.getReasonPhrase().toUpperCase().replace(' ', '_');
        };
        String message = switch (status) {
            case BAD_REQUEST -> INVALID_REQUEST_MESSAGE;
            case UNAUTHORIZED -> AUTHENTICATION_REQUIRED_MESSAGE;
            case FORBIDDEN -> FORBIDDEN_MESSAGE;
            case NOT_FOUND -> RESOURCE_NOT_FOUND_MESSAGE;
            case CONFLICT -> "The request conflicts with existing data";
            case PAYLOAD_TOO_LARGE -> "Uploaded file is too large";
            case UNSUPPORTED_MEDIA_TYPE -> UNSUPPORTED_MEDIA_TYPE_MESSAGE;
            case TOO_MANY_REQUESTS -> "Rate limit exceeded";
            case SERVICE_UNAVAILABLE -> "Service unavailable";
            default -> UNEXPECTED_ERROR_MESSAGE;
        };
        // Never echo ex.getReason(); it may contain internal details.
        return error(status, code, message, request, List.of());
    }

    // ---------------- Spring Security ----------------

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiError> handleAuthenticationException(
            AuthenticationException ex, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED",
                AUTHENTICATION_REQUIRED_MESSAGE, request, List.of());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDenied(
            AccessDeniedException ex, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", FORBIDDEN_MESSAGE, request, List.of());
    }

    // ---------------- Unexpected failures ----------------

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(
            Exception ex, HttpServletRequest request, HttpServletResponse response) {
        if (response.isCommitted()) {
            return null;
        }
        // Server-side diagnostic only: exception class + path. Never the exception
        // message, cause, stack details, SQL, credentials, or answer data.
        LOG.error("Unhandled exception processing {}: {}", request.getRequestURI(), ex.getClass().getName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR_CODE,
                UNEXPECTED_ERROR_MESSAGE, request, List.of());
    }

    private static ResponseEntity<ApiError> error(
            HttpStatus status,
            String code,
            String message,
            HttpServletRequest request,
            List<ApiError.Detail> details) {
        ApiError body = new ApiError(
                Instant.now().toString(), status.value(), code, message, request.getRequestURI(), details);
        return ResponseEntity.status(status).body(body);
    }

    private static boolean isSubmissionUniqueViolation(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof ConstraintViolationException constraintViolation) {
                String constraintName = constraintViolation.getConstraintName();
                if (constraintName != null && isSubmissionUniqueConstraint(constraintName)) {
                    return true;
                }
            }
            if (current instanceof SQLException sqlException && "23505".equals(sqlException.getSQLState())) {
                String message = sqlException.getMessage();
                if (message != null) {
                    for (String constraint : SUBMISSION_UNIQUE_CONSTRAINTS) {
                        if (message.contains(constraint)) {
                            return true;
                        }
                    }
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean isSubmissionUniqueConstraint(String constraintName) {
        return SUBMISSION_UNIQUE_CONSTRAINTS.contains(constraintName.toLowerCase(Locale.ROOT));
    }

    /** API Specification §16 error body. */
    public record ApiError(
            String timestamp,
            int status,
            String code,
            String message,
            String path,
            List<Detail> details) {

        public record Detail(
                String field,
                String message,
                @JsonInclude(JsonInclude.Include.NON_NULL) Integer rowNumber) {

            public Detail(String field, String message) {
                this(field, message, null);
            }
        }
    }
}
