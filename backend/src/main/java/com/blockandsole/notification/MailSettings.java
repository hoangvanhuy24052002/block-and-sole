package com.blockandsole.notification;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * {@code app.mail.*}: service email.
 *
 * @param from         sender shown to customers
 * @param publicUrl    storefront address used to build links in emails, without a trailing slash
 * @param pollerEnabled whether this instance delivers queued email (off in automated tests)
 * @param maxAttempts  attempts before a message is marked failed
 */
@Validated
@ConfigurationProperties(prefix = "app.mail")
public record MailSettings(
        @NotBlank @DefaultValue("Block & Sole <no-reply@blockandsole.ca>") String from,
        @NotBlank @DefaultValue("https://www.blockandsole.ca") String publicUrl,
        @DefaultValue("true") boolean pollerEnabled,
        @DefaultValue("5s") Duration pollInterval,
        @Min(1) @DefaultValue("8") int maxAttempts,
        @Min(1) @DefaultValue("20") int batchSize) {

    public String link(String path) {
        String base = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
        return base + path;
    }

    /** A storefront link in the reader's language: French pages live under /fr (D110). */
    public String link(com.blockandsole.shared.i18n.Lang lang, String path) {
        return link(lang.path(path));
    }
}
