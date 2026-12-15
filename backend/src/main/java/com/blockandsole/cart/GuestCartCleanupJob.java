package com.blockandsole.cart;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Deletes guest bags unused for 30 days, once an hour. Off in automated tests. */
@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class GuestCartCleanupJob {

    private final CartService carts;

    GuestCartCleanupJob(CartService carts) {
        this.carts = carts;
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT2M")
    void run() {
        carts.deleteStaleGuestCarts();
    }
}
