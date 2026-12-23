package com.blockandsole.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every night: empties old rows of the email outbox, so addresses are not kept for ever (D147). */
@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class OutboxCleanupJob {

    private final OutboxService outbox;

    OutboxCleanupJob(OutboxService outbox) {
        this.outbox = outbox;
    }

    @Scheduled(cron = "0 40 3 * * *", zone = "America/Toronto")
    void run() {
        outbox.emptyOld();
    }
}
