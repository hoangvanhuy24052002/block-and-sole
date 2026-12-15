package com.blockandsole.shared.error;

import com.blockandsole.shared.web.RequestIdFilter;
import java.net.URI;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.http.ProblemDetail;

/** Builds RFC 9457 Problem Details with the Block &amp; Sole extension properties. */
public final class Problems {

    /** Base for problem {@code type} URIs; documented in docs/api.md. */
    public static final String TYPE_BASE = "https://blockandsole.ca/problems/";

    private Problems() {
    }

    public static ProblemDetail of(ErrorCode code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.status(), detail);
        decorate(problem, code);
        return problem;
    }

    /** Adds {@code type}, {@code code} and {@code requestId} to a problem built elsewhere. */
    public static ProblemDetail decorate(ProblemDetail problem, ErrorCode code) {
        problem.setType(URI.create(TYPE_BASE + code.name().toLowerCase().replace('_', '-')));
        problem.setProperty("code", code.name());
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        if (requestId != null) {
            problem.setProperty("requestId", requestId);
        }
        return problem;
    }

    public static ProblemDetail withFieldErrors(ProblemDetail problem, List<FieldErrorDto> errors) {
        problem.setProperty("errors", errors);
        return problem;
    }

    /** One invalid field. {@code field} uses the request's JSON property path. */
    public record FieldErrorDto(String field, String code, String message) {
    }
}
