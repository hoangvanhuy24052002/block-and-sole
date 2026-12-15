package com.blockandsole.devseed;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code app.seed.*}: development seed data. Off by default; the dev profile turns it on. */
@ConfigurationProperties(prefix = "app.seed")
public record SeedProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("../seed-images") String imagesDir) {
}
