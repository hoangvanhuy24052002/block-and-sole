package com.blockandsole.payment;

import com.blockandsole.giftcard.GiftCardPurchaseService;
import com.blockandsole.notification.OutboxTaskHandler;
import com.blockandsole.order.OrderApi.Placed;
import com.blockandsole.order.OrderService;
import com.blockandsole.order.OrderService.PaidOutcome;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Connects orders to the payment provider. Only a verified webhook or a server-side check with the
 * provider marks an order paid (spec section 11). Provider calls run outside database transactions.
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentProvider provider;
    private final OrderService orders;
    private final JdbcClient jdbc;
    private final MeterRegistry metrics;
    private final GiftCardPurchaseService giftCards;

    PaymentService(PaymentProvider provider, OrderService orders, JdbcClient jdbc, MeterRegistry metrics,
                   GiftCardPurchaseService giftCards) {
        this.giftCards = giftCards;
        this.provider = provider;
        this.orders = orders;
        this.jdbc = jdbc;
        this.metrics = metrics;
    }

    /** The secret for the browser's payment form; starts the provider payment the first time (idempotent). */
    public String clientSecretFor(Placed order) {
        if (order.providerRef() != null) {
            return provider.clientSecret(order.providerRef());
        }
        PaymentProvider.Started started = provider.start(order.orderNumber(), order.amountDue(), order.currency(), order.email());
        orders.recordPayment(order.id(), provider.name(), started.providerRef(), order.amountDue(), order.currency());
        return started.clientSecret();
    }

    /** Server-side check after the customer returns from paying. Harmless to repeat. */
    public void checkWithProvider(Placed order) {
        if (order.providerRef() == null || !"PENDING|FAILED".contains(order.paymentStatus())) {
            return;
        }
        try {
            PaymentProvider.Status status = provider.status(order.providerRef());
            if ("SUCCEEDED".equals(status.state())) {
                if (status.amount().compareTo(order.amountDue()) != 0) {
                    log.error("Payment {} amount {} does not match order {} total", order.providerRef(), status.amount(),
                            order.orderNumber());
                    metrics.counter("payments.failures", "reason", "amount_mismatch").increment();
                    return;
                }
                succeeded(order.providerRef());
            } else if ("FAILED".equals(status.state())) {
                orders.markPaymentFailed(order.providerRef());
            } else if ("PROCESSING".equals(status.state())) {
                orders.markPaymentProcessing(order.providerRef());
            }
        } catch (PaymentProviderException e) {
            // The webhook will still arrive; the confirmation page shows "confirming".
            log.warn("Server-side payment check failed for order {}: {}", order.orderNumber(), e.getMessage());
        }
    }

    /**
     * A webhook from the provider. Signature verified first. An event is recorded only after it was fully
     * processed: when something fails halfway, the exception tells the provider to send it again, and that
     * repeat is processed (D142). Every step is safe to repeat, so duplicates, also at the same moment, are
     * harmless. Returns false when the signature is not genuine.
     */
    public boolean handleWebhook(String payload, String signature) {
        PaymentProvider.Event event;
        try {
            event = provider.parseWebhook(payload, signature);
        } catch (PaymentProvider.InvalidWebhookException e) {
            metrics.counter("payments.webhook.failures", "reason", "signature").increment();
            log.warn("Rejected webhook: {}", e.getMessage());
            return false;
        }
        boolean processed = jdbc.sql("SELECT EXISTS (SELECT 1 FROM payment_event WHERE provider = :p AND event_id = :id)")
                .param("p", provider.name()).param("id", event.id()).query(Boolean.class).single();
        if (processed) {
            log.info("Webhook event {} already handled", event.id());
            return true;
        }
        switch (event.type()) {
            case "PAYMENT_SUCCEEDED" -> succeeded(event.providerRef());
            case "PAYMENT_FAILED" -> {
                if (!giftCards.markFailed(event.providerRef())) {
                    orders.markPaymentFailed(event.providerRef());
                }
                metrics.counter("payments.failures", "reason", "declined").increment();
            }
            default -> { }
        }
        jdbc.sql("""
                        INSERT INTO payment_event (provider, event_id, type, provider_ref) VALUES (:p, :id, :t, :ref)
                        ON CONFLICT (provider, event_id) DO NOTHING
                        """)
                .param("p", provider.name()).param("id", event.id()).param("t", event.type())
                .param("ref", event.providerRef()).update();
        return true;
    }

    /**
     * Cancels the payment of an order that expired or was cancelled. When the customer turns out to have paid
     * in the meantime, it is settled as a late payment, so the money is never kept without an order.
     */
    void cancelOrSettle(String providerRef) {
        if (!provider.cancel(providerRef) && "SUCCEEDED".equals(provider.status(providerRef).state())) {
            log.info("Payment {} succeeded before it could be cancelled", providerRef);
            succeeded(providerRef);
        }
    }

    private void succeeded(String providerRef) {
        if (giftCards.markPaid(providerRef)) {
            return;
        }
        PaidOutcome outcome = orders.markPaid(providerRef);
        // ALREADY_PAID too: an earlier try may have failed between the two steps. A settled order is left alone.
        if (outcome == PaidOutcome.LATE || outcome == PaidOutcome.ALREADY_PAID) {
            long orderId = jdbc.sql("SELECT order_id FROM payment WHERE provider_ref = :ref").param("ref", providerRef)
                    .query(Long.class).single();
            orders.resolveLatePayment(orderId);
        }
    }

    /** Outbox work at the provider, retried until it succeeds. */
    @Configuration
    static class Handlers {

        @Bean
        OutboxTaskHandler paymentCancelHandler(PaymentService payments) {
            return new OutboxTaskHandler() {
                public String kind() {
                    return "PAYMENT_CANCEL";
                }

                public void handle(String target, String reference) {
                    payments.cancelOrSettle(target);
                }
            };
        }

        @Bean
        OutboxTaskHandler paymentRefundHandler(PaymentProvider provider, OrderService orders) {
            return new OutboxTaskHandler() {
                public String kind() {
                    return "PAYMENT_REFUND";
                }

                public void handle(String target, String reference) {
                    provider.refund(target);
                    orders.refundCompleted(target);
                }
            };
        }
    }
}
