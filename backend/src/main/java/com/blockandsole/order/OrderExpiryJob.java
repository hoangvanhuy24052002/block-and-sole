package com.blockandsole.order;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Expires unpaid orders (stock and coupon use given back, payment cancelled) and settles late payments. Off in automated tests. */
@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class OrderExpiryJob {

    private final OrderService orders;

    OrderExpiryJob(OrderService orders) {
        this.orders = orders;
    }

    @Scheduled(fixedDelayString = "${app.jobs.order-expiry-interval:30s}", initialDelayString = "25s")
    void run() {
        orders.expireDue();
    }
}
