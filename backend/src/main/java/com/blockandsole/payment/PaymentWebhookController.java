package com.blockandsole.payment;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Stripe webhooks. The only endpoint without CSRF: its signature is verified instead. */
@RestController
@Tag(name = "Payments")
class PaymentWebhookController {

    private final PaymentService payments;

    PaymentWebhookController(PaymentService payments) {
        this.payments = payments;
    }

    @PostMapping(path = "/api/v1/payments/stripe/webhook", consumes = "application/json")
    ResponseEntity<Void> stripe(@RequestBody String payload,
                                @RequestHeader(name = "Stripe-Signature", required = false) String signature) {
        return payments.handleWebhook(payload, signature) ? ResponseEntity.ok().build() : ResponseEntity.badRequest().build();
    }
}
