package com.blockandsole.notification;

/**
 * Carries out one kind of non-email outbox work, such as cancelling or refunding a payment at the
 * provider. Called outside any database transaction; throwing schedules a retry.
 */
public interface OutboxTaskHandler {

    /** The outbox kind handled, e.g. {@code PAYMENT_REFUND}. */
    String kind();

    /** {@code target} and {@code reference} are what {@link OutboxService#enqueueTask} stored. */
    void handle(String target, String reference) throws Exception;
}
