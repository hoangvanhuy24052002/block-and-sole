package com.blockandsole.inventory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Gives back stock held by checkouts that were never paid. Off in automated tests, which call the service. */
@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class ReservationExpiryJob {

    private final StockService stock;

    ReservationExpiryJob(StockService stock) {
        this.stock = stock;
    }

    @Scheduled(fixedDelayString = "${app.jobs.reservation-expiry-interval:30s}", initialDelayString = "20s")
    void run() {
        stock.expireDue();
    }
}
