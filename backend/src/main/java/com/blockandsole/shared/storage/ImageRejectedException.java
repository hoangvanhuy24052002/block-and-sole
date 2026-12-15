package com.blockandsole.shared.storage;

import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;

/** An uploaded file failed the image rules. The message tells the admin why. */
public class ImageRejectedException extends ApiException {

    public enum Reason {
        EMPTY, TOO_LARGE, UNSUPPORTED_TYPE, CORRUPT, TOO_SMALL, NEEDS_ROTATION
    }

    private final Reason reason;

    public ImageRejectedException(Reason reason, String message) {
        super(ErrorCode.IMAGE_REJECTED, message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
