package com.blockandsole.payment;

import com.stripe.StripeClient;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.net.RequestOptions;
import com.stripe.net.Webhook;
import com.stripe.param.PaymentIntentCreateParams;
import com.stripe.param.RefundCreateParams;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Stripe in test mode for development (spec section 3). Uses PaymentIntents with the Payment Element,
 * so card data stays inside Stripe's fields. Keys come only from the environment.
 */
@Component
class StripePaymentProvider implements PaymentProvider {

    private final String secretKey;
    private final String publishableKey;
    private final String webhookSecret;
    private final ObjectMapper json;
    private final StripeClient client;

    StripePaymentProvider(@Value("${app.stripe.secret-key:}") String secretKey,
                          @Value("${app.stripe.publishable-key:}") String publishableKey,
                          @Value("${app.stripe.webhook-secret:}") String webhookSecret, ObjectMapper json) {
        this.secretKey = secretKey;
        this.publishableKey = publishableKey;
        this.webhookSecret = webhookSecret;
        this.json = json;
        this.client = secretKey.isBlank() ? null : new StripeClient(secretKey);
    }

    @Override
    public String name() {
        return "STRIPE";
    }

    @Override
    public boolean configured() {
        // The webhook secret is checked per webhook: local development confirms payments with a server-side check.
        return client != null && !publishableKey.isBlank();
    }

    @Override
    public String publishableKey() {
        return publishableKey;
    }

    @Override
    public Started start(String orderNumber, BigDecimal amount, String currency, String receiptEmail) {
        PaymentIntentCreateParams params = PaymentIntentCreateParams.builder()
                .setAmount(cents(amount))
                .setCurrency(currency.toLowerCase(Locale.ROOT))
                .setReceiptEmail(receiptEmail)
                .setDescription((orderNumber.startsWith("GC-") ? "Block & Sole gift card " : "Block & Sole order ") + orderNumber)
                .putMetadata("order_number", orderNumber)
                .setAutomaticPaymentMethods(PaymentIntentCreateParams.AutomaticPaymentMethods.builder()
                        .setEnabled(true).build())
                .build();
        PaymentIntent intent = call(() -> client.v1().paymentIntents().create(params,
                RequestOptions.builder().setIdempotencyKey("pi-" + orderNumber).build()));
        return new Started(intent.getId(), intent.getClientSecret());
    }

    @Override
    public String clientSecret(String providerRef) {
        return call(() -> client.v1().paymentIntents().retrieve(providerRef)).getClientSecret();
    }

    @Override
    public Status status(String providerRef) {
        PaymentIntent intent = call(() -> client.v1().paymentIntents().retrieve(providerRef));
        return new Status(state(intent), BigDecimal.valueOf(intent.getAmount()).movePointLeft(2));
    }

    static String state(PaymentIntent intent) {
        return switch (intent.getStatus()) {
            case "succeeded" -> "SUCCEEDED";
            case "processing", "requires_capture" -> "PROCESSING";
            case "canceled" -> "CANCELLED";
            // After a declined card Stripe waits for another one and keeps the error of the last try.
            case "requires_payment_method" -> intent.getLastPaymentError() == null ? "OPEN" : "FAILED";
            default -> "OPEN";
        };
    }

    @Override
    public boolean cancel(String providerRef) {
        try {
            client.v1().paymentIntents().cancel(providerRef);
            return true;
        } catch (InvalidRequestException e) {
            if (!"payment_intent_unexpected_state".equals(e.getCode())) {
                throw new PaymentProviderException("Stripe cancel failed", e);
            }
            return false;
        } catch (StripeException e) {
            throw new PaymentProviderException("Stripe cancel failed", e);
        }
    }

    @Override
    public void refund(String providerRef) {
        call(() -> {
            try {
                return client.v1().refunds().create(RefundCreateParams.builder().setPaymentIntent(providerRef).build(),
                        RequestOptions.builder().setIdempotencyKey("refund-" + providerRef).build());
            } catch (InvalidRequestException e) {
                if ("charge_already_refunded".equals(e.getCode())) {
                    return null; // done before: an earlier try whose answer was lost, or by hand in Stripe
                }
                throw e;
            }
        });
    }

    @Override
    public void refund(String providerRef, BigDecimal amount, String idempotencyKey) {
        call(() -> client.v1().refunds().create(RefundCreateParams.builder().setPaymentIntent(providerRef)
                        .setAmount(cents(amount)).build(),
                RequestOptions.builder().setIdempotencyKey(idempotencyKey).build()));
    }

    @Override
    public Event parseWebhook(String payload, String signatureHeader) {
        if (webhookSecret.isBlank() || signatureHeader == null) {
            throw new InvalidWebhookException("Webhook signature missing");
        }
        try {
            Webhook.constructEvent(payload, signatureHeader, webhookSecret);
            JsonNode root = json.readTree(payload);
            String type = switch (root.path("type").asString()) {
                case "payment_intent.succeeded" -> "PAYMENT_SUCCEEDED";
                case "payment_intent.payment_failed" -> "PAYMENT_FAILED";
                default -> "OTHER";
            };
            return new Event(root.path("id").asString(), type, root.path("data").path("object").path("id").asString(null));
        } catch (SignatureVerificationException e) {
            throw new InvalidWebhookException("Webhook signature does not match");
        } catch (JacksonException e) {
            throw new InvalidWebhookException("Webhook body is not JSON");
        }
    }

    private static long cents(BigDecimal amount) {
        return amount.movePointRight(2).longValueExact();
    }

    private interface StripeCall<T> {
        T run() throws StripeException;
    }

    private <T> T call(StripeCall<T> call) {
        if (client == null) {
            throw new PaymentProviderException("Stripe is not configured", null);
        }
        try {
            return call.run();
        } catch (StripeException e) {
            // Stripe's message never contains card data; the request id helps when asking Stripe support.
            throw new PaymentProviderException("Stripe request failed (" + e.getRequestId() + "): " + e.getMessage(), e);
        }
    }
}
