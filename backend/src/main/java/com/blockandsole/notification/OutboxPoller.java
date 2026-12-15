package com.blockandsole.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs {@link OutboxSender} on a timer. Turned off in automated tests, which call the sender directly. */
@Component
@ConditionalOnProperty(name = "app.mail.poller-enabled", havingValue = "true", matchIfMissing = true)
class OutboxPoller {

    private final OutboxSender sender;

    OutboxPoller(OutboxSender sender) {
        this.sender = sender;
    }

    @Scheduled(fixedDelayString = "${app.mail.poll-interval:5s}", initialDelayString = "5s")
    void poll() {
        sender.sendDue();
    }
}
