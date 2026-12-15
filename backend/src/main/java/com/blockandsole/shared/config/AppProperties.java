package com.blockandsole.shared.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Application settings under the {@code app.*} prefix. Secrets come from environment variables only. */
@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @Valid @NotNull @DefaultValue Cookies cookies,
        @Valid @NotNull @DefaultValue Cors cors,
        @Valid @NotNull @DefaultValue Cache cache) {

    /** {@code secure} must be true everywhere except plain-HTTP local development. */
    public record Cookies(@DefaultValue("true") boolean secure) {
    }

    /** Leave empty when frontend and API share a site (the supported setup). */
    public record Cors(@DefaultValue List<String> allowedOrigins) {
    }

    /** Every cache entry expires; {@code defaultTtl} applies when a cache has no own entry. */
    public record Cache(@NotNull @DefaultValue("10m") Duration defaultTtl) {
    }
}
