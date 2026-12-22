package com.blockandsole.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.env.MockEnvironment;

/** Unsafe production settings stop the start, and the message never shows a value (Phase 17b). */
class ProductionGuardTest {

    private static MockEnvironment good() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        return env.withProperty("app.auth.mfa-encryption-key", "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
                .withProperty("app.mail.public-url", "https://www.example.com")
                .withProperty("spring.datasource.password", "a-database-password")
                .withProperty("spring.data.redis.password", "a-redis-password")
                .withProperty("spring.mail.properties.mail.smtp.starttls.required", "true");
    }

    @Test
    void safeSettingsStartWithAWarningWhenStripeHasNoKeys() {
        assertThat(ProductionGuard.problems(good())).isEmpty();
        assertThat(ProductionGuard.warnings(good())).singleElement().asString().contains("Stripe has no keys");
        assertThat(ProductionGuard.warnings(good()
                .withProperty("spring.mail.properties.mail.smtp.starttls.required", "false")))
                .anyMatch(w -> w.contains("MAIL_TLS"));
    }

    @ParameterizedTest
    @CsvSource({
            "app.seed.enabled, true, SEED_ENABLED",
            "app.auth.mfa-encryption-key, '', MFA_ENCRYPTION_KEY",
            "app.auth.mfa-encryption-key, ZGV2LW9ubHktbWZhLWtleS1ub3QtZm9yLXByb2R1Y3Q=, MFA_ENCRYPTION_KEY",
            "app.auth.mfa-encryption-key, c2hvcnQta2V5, MFA_ENCRYPTION_KEY",
            "app.auth.mfa-encryption-key, not*base64, MFA_ENCRYPTION_KEY",
            "app.cookies.secure, false, COOKIE_SECURE",
            "app.mail.public-url, http://www.example.com, APP_PUBLIC_URL",
            "spring.datasource.password, '', DB_PASSWORD",
            "spring.data.redis.password, '', REDIS_PASSWORD",
            "app.stripe.secret-key, sk_test_only-one-of-three, STRIPE_SECRET_KEY"})
    void eachUnsafeSettingIsNamedWithoutItsValue(String property, String value, String variable) {
        assertThat(ProductionGuard.problems(good().withProperty(property, value))).singleElement().asString()
                .startsWith(variable).satisfies(m -> {
                    if (value.length() > 5) {
                        assertThat(m).doesNotContain(value);
                    }
                });
    }

    @Test
    void stripeKeysMustBeOfOneKind() {
        MockEnvironment mixed = good().withProperty("app.stripe.secret-key", "sk_live_x")
                .withProperty("app.stripe.publishable-key", "pk_test_x").withProperty("app.stripe.webhook-secret", "whsec_x");
        assertThat(ProductionGuard.problems(mixed)).singleElement().asString().contains("one is a test key");
        assertThat(ProductionGuard.problems(mixed.withProperty("app.stripe.publishable-key", "pk_live_x"))).isEmpty();
        MockEnvironment test = mixed.withProperty("app.stripe.secret-key", "sk_test_x")
                .withProperty("app.stripe.publishable-key", "pk_test_x");
        assertThat(ProductionGuard.problems(test)).isEmpty();
        assertThat(ProductionGuard.warnings(test)).anyMatch(w -> w.contains("test mode"));
    }

    @Test
    void onlyTheProdProfileIsChecked() {
        GenericApplicationContext context = new GenericApplicationContext();
        MockEnvironment env = new MockEnvironment();
        context.setEnvironment(env);
        new ProductionGuard().initialize(context);
        env.setActiveProfiles("prod", "dev");
        assertThatThrownBy(() -> new ProductionGuard().initialize(context)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("never together with dev").hasMessageContaining("DB_PASSWORD");
    }
}
