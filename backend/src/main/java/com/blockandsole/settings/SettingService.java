package com.blockandsole.settings;

import com.blockandsole.shared.config.CacheNames;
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
    @Cacheable(CacheNames.SITE_INFO)
    @Transactional(readOnly = true)
    public SiteInfo siteInfo() {
        Map<String, String> values = repository.findAllByPublicValueTrue().stream()
                .collect(Collectors.toMap(Setting::getKey, Setting::getValue));
        String announcement = values.get("store.announcement");
        return new SiteInfo(
                required(values, "store.name"),
                required(values, "store.slogan"),
                announcement == null || announcement.isBlank() ? null : announcement,
                required(values, "store.support-email"),
                required(values, "store.country"),
                required(values, "store.currency"),
                required(values, "store.delivery-note"));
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
