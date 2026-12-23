package com.blockandsole.release;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Opens coming-soon products when their time comes, runs and settles draws (D87–D90), and sends due "Notify me" emails, every 15 seconds (both are
 * safe to repeat). Adding to the bag also opens due products, so sales never wait for this job. Off in tests.
 */
@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class ReleaseJob {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ReleaseJob.class);

    private final ReleaseService releases;
    private final ReleaseAlertService alerts;
    private final DrawService draws;

    ReleaseJob(ReleaseService releases, ReleaseAlertService alerts, DrawService draws) {
        this.releases = releases;
        this.alerts = alerts;
        this.draws = draws;
    }

    @Scheduled(fixedDelayString = "${app.jobs.release-interval:15s}", initialDelayString = "20s")
    void run() {
        releases.openDue();
        // Draws: run those whose entries closed (once each), then settle holds, the waitlist and closing.
        for (long id : draws.due()) {
            try {
                draws.run(id, null);
            } catch (RuntimeException e) {
                log.warn("Draw for release {} did not run: {}", id, com.blockandsole.shared.error.LogSafe.of(e));
            }
        }
        for (long id : draws.open()) {
            try {
                draws.settle(id);
            } catch (RuntimeException e) {
                log.warn("Draw for release {} not settled: {}", id, com.blockandsole.shared.error.LogSafe.of(e));
            }
        }
        alerts.sendDue();
    }
}
