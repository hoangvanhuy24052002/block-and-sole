package com.blockandsole.shared.error;

import com.blockandsole.shared.error.Problems.FieldErrorDto;
import jakarta.validation.ConstraintViolationException;
import java.util.Comparator;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every exception into RFC 9457 Problem Details with a stable {@code code}.
 * Unexpected errors are logged with the request ID and returned without internal details.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> handleApi(ApiException ex) {
        ProblemDetail problem = Problems.of(ex.code(), ex.getMessage());
        return respond(ex.fieldErrors().isEmpty() ? problem : Problems.withFieldErrors(problem, ex.fieldErrors()));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ProblemDetail> handleConstraintViolation(ConstraintViolationException ex) {
        List<FieldErrorDto> errors = ex.getConstraintViolations().stream()
                .map(v -> new FieldErrorDto(lastNode(v.getPropertyPath().toString()),
                        v.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName(),
                        v.getMessage()))
                .sorted(Comparator.comparing(FieldErrorDto::field))
                .toList();
        return respond(Problems.withFieldErrors(
                Problems.of(ErrorCode.VALIDATION_FAILED, "Some fields are not valid."), errors));
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> handleOptimisticLock(OptimisticLockingFailureException ex) {
        return respond(Problems.of(ErrorCode.CONFLICT,
                "Someone else changed this record. Reload it and try again."));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> handleIntegrity(DataIntegrityViolationException ex) {
        // PostgreSQL quotes the clashing value (often an email): masked before logging.
        log.warn("Data integrity violation: {}", LogSafe.text(ex.getMostSpecificCause().getMessage()));
        return respond(Problems.of(ErrorCode.CONFLICT,
                "The request conflicts with existing data."));
    }

    // Method security (@PreAuthorize) throws inside the controller, so these reach the advice
    // rather than the security filter chain. Rethrowing would log them as server errors.
    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedException ex) {
        return respond(Problems.of(ErrorCode.ACCESS_DENIED,
                "You do not have permission to do this."));
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ProblemDetail> handleAuthentication(AuthenticationException ex) {
        return respond(Problems.of(ErrorCode.UNAUTHENTICATED, "Sign in to continue."));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        log.error("Unhandled exception: {}", LogSafe.trace(ex));
        return respond(Problems.of(ErrorCode.INTERNAL_ERROR,
                "Something went wrong on our side. Please try again."));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldErrorDto> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(GlobalExceptionHandler::toDto)
                .sorted(Comparator.comparing(FieldErrorDto::field))
                .toList();
        ProblemDetail problem = Problems.withFieldErrors(
                Problems.of(ErrorCode.VALIDATION_FAILED, "Some fields are not valid."), errors);
        return new ResponseEntity<>(problem, headers, problem.getStatus());
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status,
            WebRequest request) {
        List<FieldErrorDto> errors = ex.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> new FieldErrorDto(
                                result.getMethodParameter().getParameterName(),
                                error.getCodes() != null && error.getCodes().length > 0
                                        ? lastNode(error.getCodes()[error.getCodes().length - 1])
                                        : "Invalid",
                                error.getDefaultMessage())))
                .sorted(Comparator.comparing(FieldErrorDto::field))
                .toList();
        ProblemDetail problem = Problems.withFieldErrors(
                Problems.of(ErrorCode.VALIDATION_FAILED, "Some fields are not valid."), errors);
        return new ResponseEntity<>(problem, headers, problem.getStatus());
    }

    /** Framework exceptions (404, 405, unreadable body...) already carry a ProblemDetail body. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body,
            HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem) {
            Problems.decorate(problem, codeFor(statusCode));
            if (statusCode.value() == HttpStatus.BAD_REQUEST.value()
                    && problem.getDetail() != null && problem.getDetail().startsWith("Failed to read request")) {
                problem.setDetail("The request body could not be read.");
            }
        }
        return response;
    }

    private static ErrorCode codeFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 400 -> ErrorCode.MALFORMED_REQUEST;
            case 401 -> ErrorCode.UNAUTHENTICATED;
            case 403 -> ErrorCode.ACCESS_DENIED;
            case 404 -> ErrorCode.NOT_FOUND;
            case 405 -> ErrorCode.METHOD_NOT_ALLOWED;
            case 409 -> ErrorCode.CONFLICT;
            case 415 -> ErrorCode.UNSUPPORTED_MEDIA_TYPE;
            case 429 -> ErrorCode.RATE_LIMITED;
            default -> status.is4xxClientError() ? ErrorCode.MALFORMED_REQUEST : ErrorCode.INTERNAL_ERROR;
        };
    }

    private static FieldErrorDto toDto(FieldError error) {
        return new FieldErrorDto(error.getField(),
                error.getCode() == null ? "Invalid" : error.getCode(),
                error.getDefaultMessage());
    }

    private static String lastNode(String path) {
        int dot = path.lastIndexOf('.');
        return dot >= 0 ? path.substring(dot + 1) : path;
    }

    private static ResponseEntity<ProblemDetail> respond(ProblemDetail problem) {
        return ResponseEntity.status(problem.getStatus()).body(problem);
    }
}
