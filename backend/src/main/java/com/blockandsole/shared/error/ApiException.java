package com.blockandsole.shared.error;

import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.util.List;

/**
 * Business error that maps to a Problem Details response. Services throw this (or a subclass);
 * the message is shown to the client, so it must never contain internal details.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final List<FieldErrorDto> fieldErrors;

    public ApiException(ErrorCode code, String message) {
        this(code, message, List.of());
    }

    public ApiException(ErrorCode code, String message, List<FieldErrorDto> fieldErrors) {
        super(message);
        this.code = code;
        this.fieldErrors = List.copyOf(fieldErrors);
    }

    public ErrorCode code() {
        return code;
    }

    /** Field errors for the {@code errors} list; empty for errors about the request as a whole. */
    public List<FieldErrorDto> fieldErrors() {
        return fieldErrors;
    }

    public static ApiException notFound(String what) {
        return new ApiException(ErrorCode.NOT_FOUND, what + " was not found.");
    }
}
