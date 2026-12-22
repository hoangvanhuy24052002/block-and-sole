package com.blockandsole.shared.error;

import org.springframework.http.HttpStatus;

/**
 * Stable error codes returned in the {@code code} property of every Problem Details response.
 * Clients branch on these codes, never on the human-readable detail text, so never rename one.
 */
public enum ErrorCode {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST),
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED),
    ACCESS_DENIED(HttpStatus.FORBIDDEN),
    CSRF_INVALID(HttpStatus.FORBIDDEN),
    NOT_FOUND(HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE),
    CONFLICT(HttpStatus.CONFLICT),
    IMAGE_REJECTED(HttpStatus.UNPROCESSABLE_CONTENT),
    PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
    STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
    ACCOUNT_DISABLED(HttpStatus.FORBIDDEN),
    TOKEN_INVALID(HttpStatus.BAD_REQUEST),
    LIMIT_REACHED(HttpStatus.CONFLICT),
    OUT_OF_STOCK(HttpStatus.CONFLICT),
    COUPON_REJECTED(HttpStatus.UNPROCESSABLE_CONTENT),
    PAYMENTS_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    CHECKOUT_CHANGED(HttpStatus.CONFLICT),
    ORDER_NOT_CANCELLABLE(HttpStatus.CONFLICT),
    /** The order is not at the step this action needs (already packed, not paid, ...). */
    ORDER_STATE(HttpStatus.CONFLICT),
    /** Someone else saved the record since it was loaded (optimistic locking): reload and try again. */
    STALE_VERSION(HttpStatus.CONFLICT),
    /** The record is still used elsewhere (products, sub-categories...), so it cannot be deleted. */
    IN_USE(HttpStatus.CONFLICT),
    /** The product does not meet the publish rules; {@code errors} lists what is missing (field = add-a-shoe step). */
    PUBLISH_BLOCKED(HttpStatus.UNPROCESSABLE_CONTENT),
    /** The account has an order or return in progress, so it cannot be deleted yet (D113). */
    ACCOUNT_DELETE_BLOCKED(HttpStatus.CONFLICT),
    /** A release that is not on sale for this buyer now: not open yet, delayed or cancelled (D81). */
    RELEASE_CLOSED(HttpStatus.CONFLICT),
    /** More pairs of a release than one customer may buy (D83). */
    PURCHASE_LIMIT(HttpStatus.CONFLICT),
    /** A members-only release: needs a signed-in account with a confirmed email (D86). */
    MEMBERS_ONLY(HttpStatus.FORBIDDEN),
    /** A closed support ticket takes no new messages; the customer opens a new one (D98). */
    TICKET_CLOSED(HttpStatus.CONFLICT),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
