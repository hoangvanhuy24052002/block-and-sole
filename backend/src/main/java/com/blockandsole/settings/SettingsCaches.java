package com.blockandsole.settings;

import com.blockandsole.shared.config.CacheDefinition;
import com.blockandsole.shared.config.CacheNames;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SettingsCaches {

    @Bean
    CacheDefinition siteInfoCache() {
        return new CacheDefinition(CacheNames.SITE_INFO, Duration.ofMinutes(5), SiteInfo.class);
    }
}
