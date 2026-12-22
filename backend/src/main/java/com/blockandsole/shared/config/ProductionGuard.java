package com.blockandsole.shared.config;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.util.StringUtils;

/**
 * Stops a {@code prod} start with settings that are only safe on a developer's computer (Phase 17b). It runs before
 * anything connects to the database. Messages name the environment variable to fix and never its value.
 */
public final class ProductionGuard implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    /** Published in application-dev.yml, so it protects nothing. */
    static final String PUBLIC_DEV_KEY = "ZGV2LW9ubHktbWZhLWtleS1ub3QtZm9yLXByb2R1Y3Q=";

    private static final Logger log = LoggerFactory.getLogger(ProductionGuard.class);

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        Environment env = context.getEnvironment();
        if (!env.acceptsProfiles(Profiles.of("prod"))) {
            return;
        }
        List<String> problems = problems(env);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("The shop will not start with these settings:\n - "
                    + String.join("\n - ", problems));
        }
        warnings(env).forEach(log::warn);
    }

    static List<String> problems(Environment env) {
        List<String> out = new ArrayList<>();
        if (env.acceptsProfiles(Profiles.of("dev"))) {
            out.add("SPRING_PROFILES_ACTIVE: use prod alone, never together with dev.");
        }
        if (env.getProperty("app.seed.enabled", Boolean.class, false)) {
            out.add("SEED_ENABLED: demo data must be off.");
        }
        String key = env.getProperty("app.auth.mfa-encryption-key", "");
        if (PUBLIC_DEV_KEY.equals(key) || !is32Bytes(key)) {
            out.add("MFA_ENCRYPTION_KEY: set your own key (openssl rand -base64 32).");
        }
        if (!env.getProperty("app.cookies.secure", Boolean.class, true)) {
            out.add("COOKIE_SECURE: must be true, so sign-in cookies travel over HTTPS only.");
        }
        if (!env.getProperty("app.mail.public-url", "").startsWith("https://")) {
            out.add("APP_PUBLIC_URL: must be the shop's https:// address.");
        }
        if (!StringUtils.hasText(env.getProperty("spring.datasource.password"))) {
            out.add("DB_PASSWORD: must be set.");
        }
        if (!StringUtils.hasText(env.getProperty("spring.data.redis.password"))) {
            out.add("REDIS_PASSWORD: must be set.");
        }
        List<String> stripe = stripe(env);
        long set = stripe.stream().filter(StringUtils::hasText).count();
        if (set != 0 && set != 3) {
            out.add("STRIPE_SECRET_KEY, STRIPE_PUBLISHABLE_KEY and STRIPE_WEBHOOK_SECRET: set all three or none.");
        } else if (set == 3 && stripe.get(0).contains("_live_") != stripe.get(1).contains("_live_")) {
            out.add("STRIPE_SECRET_KEY and STRIPE_PUBLISHABLE_KEY: one is a test key and the other is live.");
        }
        return out;
    }

    static List<String> warnings(Environment env) {
        List<String> out = new ArrayList<>();
        List<String> stripe = stripe(env);
        if (stripe.stream().noneMatch(StringUtils::hasText)) {
            out.add("Stripe has no keys: checkout will say payments are unavailable.");
        } else if (!stripe.get(0).contains("_live_")) {
            out.add("Stripe is in test mode: no real payments.");
        }
        if (!env.getProperty("spring.mail.properties.mail.smtp.starttls.required", Boolean.class, false)) {
            out.add("MAIL_TLS is off: email leaves this server without encryption.");
        }
        return out;
    }

    private static List<String> stripe(Environment env) {
        return Stream.of("secret-key", "publishable-key", "webhook-secret")
                .map(k -> env.getProperty("app.stripe." + k, "")).toList();
    }

    private static boolean is32Bytes(String base64) {
        try {
            return Base64.getDecoder().decode(base64).length == 32;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
