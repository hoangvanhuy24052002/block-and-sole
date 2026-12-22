package com.blockandsole.settings;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.payment.PaymentProvider;
import com.blockandsole.settings.SettingDefinitions.Definition;
import com.blockandsole.settings.SettingsAdminApi.Integrations;
import com.blockandsole.settings.SettingsAdminApi.SettingChange;
import com.blockandsole.settings.SettingsAdminApi.SettingItem;
import com.blockandsole.settings.SettingsAdminApi.SettingsView;
import com.blockandsole.shared.config.CacheNames;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.storage.StorageService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The admin Settings screen (spec section 14): store details, delivery prices, return window, low-stock
 * threshold and social links. Every save is all-or-nothing, version-checked per setting and audited.
 * Payment, email and storage secrets stay in environment variables; this screen only says whether they are set.
 */
@Service
public class SettingsAdminService {

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CacheManager caches;
    private final PaymentProvider payments;
    private final StorageService storage;
    private final String webhookSecret;
    private final String mailHost;
    private final String mailFrom;

    SettingsAdminService(JdbcClient jdbc, AuditService audit, CacheManager caches, PaymentProvider payments,
                         StorageService storage, @Value("${app.stripe.webhook-secret:}") String webhookSecret,
                         @Value("${spring.mail.host:}") String mailHost, @Value("${app.mail.from:}") String mailFrom) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.caches = caches;
        this.payments = payments;
        this.storage = storage;
        this.webhookSecret = webhookSecret;
        this.mailHost = mailHost;
        this.mailFrom = mailFrom;
    }

    private record Row(String value, String description, long version) {
    }

    @Transactional(readOnly = true)
    public SettingsView view() {
        Map<String, Row> rows = rows(false);
        List<SettingItem> items = new ArrayList<>();
        for (Definition d : SettingDefinitions.ALL) {
            Row row = rows.get(d.key());
            if (row == null) {
                continue;
            }
            items.add(new SettingItem(d.key(), d.group(), d.kind().name(), row.value(), row.description(), d.required(),
                    d.maxLength(), d.min() == null ? null : d.min().toPlainString(),
                    d.max() == null ? null : d.max().toPlainString(), row.version()));
        }
        return new SettingsView(items, integrations());
    }

    private static final List<String> LEVEL_SPEND = List.of("rewards.spend.street", "rewards.spend.gold", "rewards.spend.elite");

    /** Each rewards level must need more spend than the one below it. */
    private static void levelSpendInOrder(List<SettingChange> changes, Map<String, Row> current) {
        Map<String, String> value = new HashMap<>();
        LEVEL_SPEND.forEach(k -> value.put(k, current.containsKey(k) ? current.get(k).value() : "0"));
        changes.stream().filter(c -> LEVEL_SPEND.contains(c.key())).forEach(c -> value.put(c.key(), c.value().trim()));
        for (int i = 1; i < LEVEL_SPEND.size(); i++) {
            if (new BigDecimal(value.get(LEVEL_SPEND.get(i))).compareTo(new BigDecimal(value.get(LEVEL_SPEND.get(i - 1)))) <= 0) {
                String key = LEVEL_SPEND.get(i);
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some settings are not valid.",
                        List.of(new FieldErrorDto(key, "INVALID", "Each level needs more spend than the level below it.")));
            }
        }
    }

    /** Saves every change or none. A setting changed by someone else since it was loaded is a 409 STALE_VERSION. */
    @Transactional
    public SettingsView update(List<SettingChange> changes, long actorId) {
        List<FieldErrorDto> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (SettingChange c : changes) {
            Definition d = SettingDefinitions.find(c.key()).orElse(null);
            if (d == null || !seen.add(c.key())) {
                errors.add(new FieldErrorDto(c.key(), "UNKNOWN", "This setting can't be changed here."));
                continue;
            }
            String problem = d.problem(c.value());
            if (problem != null) {
                errors.add(new FieldErrorDto(c.key(), "INVALID", problem));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some settings are not valid.", errors);
        }
        Map<String, Row> current = rows(true);
        levelSpendInOrder(changes, current);
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        for (SettingChange c : changes) {
            Row row = current.get(c.key());
            if (row == null) {
                throw ApiException.notFound("Setting");
            }
            if (row.version() != c.version()) {
                throw new ApiException(ErrorCode.STALE_VERSION,
                        "Someone else changed these settings since you opened them. Reload and try again.");
            }
            String value = SettingDefinitions.BY_KEY.get(c.key()).normalise(c.value());
            if (value.equals(row.value())) {
                continue;
            }
            jdbc.sql("UPDATE setting SET value = :v, version = version + 1, updated_at = now() WHERE setting_key = :k")
                    .param("v", value).param("k", c.key()).update();
            before.put(c.key(), row.value());
            after.put(c.key(), value);
        }
        if (!after.isEmpty()) {
            audit.record(actorId, new Change("settings.update", "setting", "store",
                    "Changed " + after.size() + " store setting(s)", before, after));
            // Transaction-aware caches clear after commit.
            Cache site = caches.getCache(CacheNames.SITE_INFO);
            if (site != null) {
                site.clear();
            }
        }
        return view();
    }

    private Map<String, Row> rows(boolean lock) {
        Map<String, Row> rows = new LinkedHashMap<>();
        jdbc.sql("SELECT setting_key, value, description, version FROM setting WHERE setting_key IN (:keys)"
                        + (lock ? " ORDER BY setting_key FOR UPDATE" : ""))
                .param("keys", SettingDefinitions.BY_KEY.keySet())
                .query((rs, n) -> rows.put(rs.getString("setting_key"),
                        new Row(rs.getString("value"), rs.getString("description"), rs.getLong("version"))))
                .list();
        return rows;
    }

    private Integrations integrations() {
        boolean paid = payments.configured();
        String key = payments.publishableKey() == null ? "" : payments.publishableKey();
        String mode = !paid ? null : key.startsWith("pk_test_") ? "TEST" : key.startsWith("pk_live_") ? "LIVE" : "UNKNOWN";
        long failed = jdbc.sql("""
                        SELECT count(*) FROM outbox_message
                        WHERE kind = 'EMAIL' AND status = 'FAILED' AND created_at > now() - INTERVAL '7 days'
                        """).query(Long.class).single();
        long waiting = jdbc.sql("""
                        SELECT count(*) FROM outbox_message
                        WHERE kind = 'EMAIL' AND status = 'PENDING' AND created_at < now() - INTERVAL '1 hour'
                        """).query(Long.class).single();
        List<String> refunds = jdbc.sql("""
                        SELECT subject FROM outbox_message
                        WHERE kind IN ('REFUND', 'PAYMENT_REFUND') AND status = 'FAILED' ORDER BY id DESC
                        """).query(String.class).list();
        return new Integrations(paid, mode, paid && !webhookSecret.isBlank(), !mailHost.isBlank() && !mailFrom.isBlank(),
                mailFrom.isBlank() ? null : mailFrom, failed, waiting, storage.provider().name(),
                refunds.size(), refunds.stream().distinct().limit(20).toList());
    }
}
