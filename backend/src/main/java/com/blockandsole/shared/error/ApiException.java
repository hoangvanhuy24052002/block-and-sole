package com.blockandsole.shared.error;

/**
 * Business error that maps to a Problem Details response. Services throw this (or a subclass);
 * the message is shown to the client, so it must never contain internal details.
 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;

    public ApiException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }

    public static ApiException notFound(String what) {
        return new ApiException(ErrorCode.NOT_FOUND, what + " was not found.");
    }
}
