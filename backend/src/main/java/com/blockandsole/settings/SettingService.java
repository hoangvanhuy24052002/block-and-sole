package com.blockandsole.settings;

import com.blockandsole.shared.config.CacheNames;
import java.math.BigDecimal;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettingService {

    private final SettingRepository repository;

    SettingService(SettingRepository repository) {
        this.repository = repository;
    }

    /** Public store details. Cached for 5 minutes; Phase 10 admin edits evict after commit. */
    @Cacheable(cacheNames = CacheNames.SITE_INFO, key = "T(com.blockandsole.shared.i18n.Lang).ofRequest()")
    @Transactional(readOnly = true)
    public SiteInfo siteInfo() {
        Map<String, String> values = repository.findAllByPublicValueTrue().stream()
                .collect(Collectors.toMap(Setting::getKey, Setting::getValue));
        // French pages use the ".fr" text when it is filled in, otherwise the English (D112).
        boolean fr = com.blockandsole.shared.i18n.Lang.ofRequest().fr();
        java.util.function.Function<String, String> pick = key -> {
            String french = fr ? blankToNull(values.get(key + ".fr")) : null;
            return french != null ? french : values.get(key);
        };
        String announcement = pick.apply("store.announcement");
        return new SiteInfo(
                required(values, "store.name"),
                pick.apply("store.slogan"),
                announcement == null || announcement.isBlank() ? null : announcement,
                required(values, "store.support-email"),
                required(values, "store.country"),
                required(values, "store.currency"),
                pick.apply("store.delivery-note"),
                blankToNull(values.get("store.phone")),
                blankToNull(values.get("store.address")),
                Integer.parseInt(values.getOrDefault("returns.window-days", "30").trim()),
                SOCIAL_NETWORKS.stream()
                        .filter(n -> blankToNull(values.get("social." + n)) != null)
                        .map(n -> new SiteInfo.SocialLink(n, values.get("social." + n).trim()))
                        .toList());
    }

    /** A money setting such as a delivery price. Read from PostgreSQL every time: it is one indexed row. */
    @Transactional(readOnly = true)
    public BigDecimal decimal(String key) {
        return repository.findById(key).map(s -> new BigDecimal(s.getValue().trim()))
                .orElseThrow(() -> new IllegalStateException("Required setting is missing: " + key));
    }

    /** A text setting, or empty when missing or blank. Read from PostgreSQL every time. */
    @Transactional(readOnly = true)
    public java.util.Optional<String> text(String key) {
        return repository.findById(key).map(Setting::getValue).map(String::trim).filter(v -> !v.isEmpty());
    }

    /** Social networks in the order the footer shows them. */
    static final java.util.List<String> SOCIAL_NETWORKS = java.util.List.of("instagram", "tiktok", "youtube", "facebook", "x");

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String required(Map<String, String> values, String key) {
        String value = values.get(key);
        if (value == null || value.isBlank()) {
            // A missing core setting is a deployment error, not a client error.
            throw new IllegalStateException("Required public setting is missing: " + key);
        }
        return value;
    }
}
