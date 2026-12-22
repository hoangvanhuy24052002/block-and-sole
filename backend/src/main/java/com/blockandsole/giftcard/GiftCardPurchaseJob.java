package com.blockandsole.giftcard;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Finds gift cards that were paid without a webhook getting through. Safe to repeat. Off in automated tests. */
@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class GiftCardPurchaseJob {

    private final GiftCardPurchaseService purchases;

    GiftCardPurchaseJob(GiftCardPurchaseService purchases) {
        this.purchases = purchases;
    }

    @Scheduled(fixedDelayString = "${app.jobs.gift-card-check-interval:15m}", initialDelayString = "4m")
    void run() {
        purchases.checkUnpaid();
    }
}
