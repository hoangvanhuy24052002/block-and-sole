package com.blockandsole.payment;

import java.math.BigDecimal;

/**
 * Takes payments with a provider (spec section 11). Stripe is the real one; a fake exists only in
 * automated tests. Card details go from the browser straight to the provider, never to this server.
 * Methods talk to the provider over the network: never call them inside a database transaction.
 */
public interface PaymentProvider {

    String name();

    /** False when keys are missing: checkout then says payments are unavailable instead of failing later. */
    boolean configured();

    /** The browser-side key (Stripe's publishable key). Not secret. */
    String publishableKey();

    /** Starts a payment for an order. Idempotent per order number: a retry returns the same payment. */
    Started start(String orderNumber, BigDecimal amount, String currency, String receiptEmail);

    /** The secret the browser's payment form needs to finish an existing payment. */
    String clientSecret(String providerRef);

    /** Asks the provider for the payment's state (the server-side check the spec allows). */
    Status status(String providerRef);

    /**
     * Cancels a payment that was never completed. Safe to repeat. Returns false when the provider refuses
     * because of the payment's state (already paid, still processing or already cancelled): ask {@link #status}.
     */
    boolean cancel(String providerRef);

    /** Refunds a completed payment in full. Safe to repeat (keyed by the payment). */
    void refund(String providerRef);

    /**
     * Refunds part of a completed payment (staff refunds, Phase 9). {@code idempotencyKey} is unique per
     * refund, so a retried outbox task never refunds twice.
     */
    void refund(String providerRef, BigDecimal amount, String idempotencyKey);

    /** Verifies a webhook's signature and reads it. Throws {@link InvalidWebhookException} when it is not genuine. */
    Event parseWebhook(String payload, String signatureHeader);

    record Started(String providerRef, String clientSecret) {
    }

    /** {@code state}: SUCCEEDED, PROCESSING, OPEN (waiting for the customer), FAILED (declined; they may try again) or CANCELLED. */
    record Status(String state, BigDecimal amount) {
    }

    /** {@code type}: PAYMENT_SUCCEEDED, PAYMENT_FAILED or OTHER. */
    record Event(String id, String type, String providerRef) {
    }

    class InvalidWebhookException extends RuntimeException {
        public InvalidWebhookException(String message) {
            super(message);
        }
    }
}
