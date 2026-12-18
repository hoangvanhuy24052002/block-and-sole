package com.blockandsole.rewards;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Birthday points and expiry, once an hour (both are safe to repeat). Off in automated tests. */
@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class RewardsJob {

    private final RewardsService rewards;

    RewardsJob(RewardsService rewards) {
        this.rewards = rewards;
    }

    @Scheduled(fixedDelayString = "${app.jobs.rewards-interval:1h}", initialDelayString = "2m")
    void run() {
        rewards.birthdays();
        rewards.expire();
    }
}
