package com.blockandsole.payment;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Test-only payment provider (spec section 11 allows a fake only in automated tests). Webhooks are
 * "signed" with the header value {@link #SIGNATURE}; Stripe's real signature check is tested separately.
 */
@Component
@Primary
public class FakePaymentProvider implements PaymentProvider {

    public static final String SIGNATURE = "fake-signature";

    private final ObjectMapper json;
    public volatile boolean configured = true;
    public final AtomicInteger starts = new AtomicInteger();
    public final Map<String, Status> states = new ConcurrentHashMap<>();
    public final List<String> cancelled = new CopyOnWriteArrayList<>();
    public final List<String> refunded = new CopyOnWriteArrayList<>();
    /** Partial refunds: "providerRef amount key". */
    public final List<String> partialRefunds = new CopyOnWriteArrayList<>();
    /** When true, partial refunds fail (the outbox retries). */
    public volatile boolean failRefunds;

    FakePaymentProvider(ObjectMapper json) {
        this.json = json;
    }

    @Override
    public String name() {
        return "FAKE";
    }

    @Override
    public boolean configured() {
        return configured;
    }

    @Override
    public String publishableKey() {
        return "pk_test_fake";
    }

    @Override
    public Started start(String orderNumber, BigDecimal amount, String currency, String receiptEmail) {
        starts.incrementAndGet();
        String ref = "pi_" + orderNumber;
        states.putIfAbsent(ref, new Status("OPEN", amount));
        return new Started(ref, ref + "_secret");
    }

    @Override
    public String clientSecret(String providerRef) {
        return providerRef + "_secret";
    }

    @Override
    public Status status(String providerRef) {
        return states.getOrDefault(providerRef, new Status("OPEN", BigDecimal.ZERO));
    }

    @Override
    public boolean cancel(String providerRef) {
        if ("SUCCEEDED".equals(status(providerRef).state())) {
            return false;
        }
        cancelled.add(providerRef);
        return true;
    }

    @Override
    public void refund(String providerRef) {
        refunded.add(providerRef);
    }

    @Override
    public void refund(String providerRef, BigDecimal amount, String idempotencyKey) {
        if (failRefunds) {
            throw new PaymentProviderException("Fake refund failure", null);
        }
        partialRefunds.add(providerRef + " " + amount.toPlainString() + " " + idempotencyKey);
    }

    @Override
    public Event parseWebhook(String payload, String signatureHeader) {
        if (!SIGNATURE.equals(signatureHeader)) {
            throw new InvalidWebhookException("bad signature");
        }
        try {
            JsonNode root = json.readTree(payload);
            String type = switch (root.path("type").asString()) {
                case "payment_intent.succeeded" -> "PAYMENT_SUCCEEDED";
                case "payment_intent.payment_failed" -> "PAYMENT_FAILED";
                default -> "OTHER";
            };
            return new Event(root.path("id").asString(), type, root.path("data").path("object").path("id").asString());
        } catch (Exception e) {
            throw new InvalidWebhookException("not json");
        }
    }

    public void reset() {
        configured = true;
        starts.set(0);
        states.clear();
        cancelled.clear();
        refunded.clear();
        partialRefunds.clear();
        failRefunds = false;
    }

    public static String event(String id, String type, String ref) {
        return "{\"id\":\"%s\",\"type\":\"%s\",\"data\":{\"object\":{\"id\":\"%s\"}}}".formatted(id, type, ref);
    }
}
