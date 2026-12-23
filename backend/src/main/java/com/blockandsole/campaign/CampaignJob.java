package com.blockandsole.campaign;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every minute: starts scheduled campaigns, queues up to 300 campaign emails (D107) and sends due price-drop digests
 * (D106). Each step is safe to repeat. Off in tests.
 */
@Component
@ConditionalOnProperty(name = "app.jobs.enabled", havingValue = "true", matchIfMissing = true)
class CampaignJob {

    private static final Logger log = LoggerFactory.getLogger(CampaignJob.class);

    private final CampaignSender sender;

    CampaignJob(CampaignSender sender) {
        this.sender = sender;
    }

    @Scheduled(fixedDelayString = "${app.jobs.campaign-interval:60s}", initialDelayString = "30s")
    void run() {
        try {
            sender.startDue();
            // Campaigns and price drops share one limit a minute.
            int left = CampaignSender.BATCH - sender.sendBatch(CampaignSender.BATCH);
            if (left > 0) {
                sender.sendDigests(left);
            }
        } catch (RuntimeException e) {
            log.warn("Campaign job did not finish: {}", com.blockandsole.shared.error.LogSafe.of(e));
        }
    }
}
