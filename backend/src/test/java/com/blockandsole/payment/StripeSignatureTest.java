package com.blockandsole.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/** Stripe's webhook signature check, with a payload signed the way Stripe signs it. No network. */
class StripeSignatureTest {

    static final String SECRET = "whsec_test_only_secret";
    final StripePaymentProvider stripe = new StripePaymentProvider("sk_test_x", "pk_test_x", SECRET, new ObjectMapper());

    static String sign(String payload, long time, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String v1 = HexFormat.of().formatHex(mac.doFinal((time + "." + payload).getBytes(StandardCharsets.UTF_8)));
        return "t=" + time + ",v1=" + v1;
    }

    @Test
    void aGenuineEventIsReadAndAForgedOneIsRefused() throws Exception {
        String payload = FakePaymentProvider.event("evt_1", "payment_intent.succeeded", "pi_123");
        long now = System.currentTimeMillis() / 1000;
        PaymentProvider.Event event = stripe.parseWebhook(payload, sign(payload, now, SECRET));
        assertThat(event).isEqualTo(new PaymentProvider.Event("evt_1", "PAYMENT_SUCCEEDED", "pi_123"));

        assertThatThrownBy(() -> stripe.parseWebhook(payload, sign(payload, now, "whsec_wrong")))
                .isInstanceOf(PaymentProvider.InvalidWebhookException.class);
        String tampered = payload.replace("pi_123", "pi_999");
        assertThatThrownBy(() -> stripe.parseWebhook(tampered, sign(payload, now, SECRET)))
                .isInstanceOf(PaymentProvider.InvalidWebhookException.class);
        // Replays older than Stripe's 5-minute tolerance are refused.
        assertThatThrownBy(() -> stripe.parseWebhook(payload, sign(payload, now - 3600, SECRET)))
                .isInstanceOf(PaymentProvider.InvalidWebhookException.class);
        assertThatThrownBy(() -> stripe.parseWebhook(payload, null))
                .isInstanceOf(PaymentProvider.InvalidWebhookException.class);
    }

    @Test
    void withoutKeysStripeIsNotConfigured() {
        assertThat(new StripePaymentProvider("", "", "", new ObjectMapper()).configured()).isFalse();
        assertThat(stripe.configured()).isTrue();
    }
}
