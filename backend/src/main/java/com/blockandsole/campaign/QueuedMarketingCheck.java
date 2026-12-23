package com.blockandsole.campaign;

import com.blockandsole.campaign.MarketingApi.Topic;
import com.blockandsole.notification.MarketingGate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Consent, checked a last time for marketing email that waited in the queue (D149). */
@Component
class QueuedMarketingCheck implements MarketingGate {

    private static final Pattern KEY = Pattern.compile("[?&]key=([A-Za-z0-9_-]+)");
    private static final Pattern TOPIC = Pattern.compile("[?&]topic=([A-Z_]+)");

    private final SubscriptionService subscriptions;
    private final JdbcClient jdbc;

    QueuedMarketingCheck(SubscriptionService subscriptions, JdbcClient jdbc) {
        this.subscriptions = subscriptions;
        this.jdbc = jdbc;
    }

    @Override
    public boolean stillWanted(String oneClickAddress) {
        Matcher key = KEY.matcher(oneClickAddress);
        if (!key.find()) {
            return false;
        }
        Matcher topic = TOPIC.matcher(oneClickAddress);
        Topic named = topic.find() ? Topic.valueOf(topic.group(1)) : null;
        boolean wanted = subscriptions.resolve(key.group(1)).filter(k -> {
            Topic t = named != null ? named : k.campaignTopic();
            return t != null && subscriptions.canSend(k.subscriberId(), t);
        }).isPresent();
        if (!wanted) {
            // The campaign's results count this person as skipped, not as sent.
            jdbc.sql("UPDATE campaign_recipient SET status = 'SKIPPED' WHERE recipient_key = :k").param("k", key.group(1)).update();
        }
        return wanted;
    }
}
