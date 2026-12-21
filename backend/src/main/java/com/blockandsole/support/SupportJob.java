package com.blockandsole.support;

import com.blockandsole.notification.InAppNotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Once an hour: closes tickets resolved 14 days ago or more (D98) and removes in-app notifications older than
 * 90 days (D99). Off in automated tests (they call the services directly).
 */
@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class SupportJob {

    static final int AUTO_CLOSE_DAYS = 14;
    private static final Logger log = LoggerFactory.getLogger(SupportJob.class);

    private final SupportService support;
    private final InAppNotificationService notifications;

    SupportJob(SupportService support, InAppNotificationService notifications) {
        this.support = support;
        this.notifications = notifications;
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT3M")
    void run() {
        int closed = support.autoClose(AUTO_CLOSE_DAYS);
        int purged = notifications.purge();
        if (closed > 0 || purged > 0) {
            log.info("Support job closed {} ticket(s) and removed {} old notification(s)", closed, purged);
        }
    }
}
