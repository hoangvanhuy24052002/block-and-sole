package com.blockandsole.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs {@link OutboxSender} on a timer: email on its own thread, refunds and other tasks with the other jobs. Turned off in automated tests, which call the sender directly. */
@Component
@ConditionalOnProperty(name = "app.mail.poller-enabled", havingValue = "true", matchIfMissing = true)
class OutboxPoller {

    private final OutboxSender sender;

    OutboxPoller(OutboxSender sender) {
        this.sender = sender;
    }

    @Scheduled(fixedDelayString = "${app.mail.poll-interval:5s}", initialDelayString = "5s", scheduler = "mailScheduler")
    void sendEmails() {
        sender.sendEmails();
    }

    @Scheduled(fixedDelayString = "${app.mail.poll-interval:5s}", initialDelayString = "5s")
    void runTasks() {
        sender.runTasks();
    }
}
