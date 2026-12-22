package com.blockandsole.settings;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Requests and responses of the admin Settings screen. */
public final class SettingsAdminApi {

    private SettingsAdminApi() {
    }

    /**
     * One setting. {@code kind}: TEXT, LONG_TEXT, EMAIL, PHONE, URL, MONEY, INTEGER or READ_ONLY. {@code min} and
     * {@code max} are set for numbers.
     */
    public record SettingItem(String key, String group, String kind, String value, String description, boolean required,
                              int maxLength, String min, String max, long version) {
    }

    /**
     * Whether payment, email and image storage are set up. Only states, never keys or passwords.
     * {@code paymentMode}: TEST, LIVE or UNKNOWN; null when payment is not configured. {@code refundsFailed}:
     * refunds the provider refused until the retries ran out, with their (newest 20) orders.
     */
    public record Integrations(boolean paymentConfigured, String paymentMode, boolean paymentWebhookConfigured,
                               boolean emailConfigured, String emailFrom, long emailFailedLastWeek,
                               long emailWaitingOverHour, String imageStorage, int refundsFailed,
                               List<String> refundsFailedOrders) {
    }

    public record SettingsView(List<SettingItem> settings, Integrations integrations) {
    }

    public record SettingChange(@NotBlank @Size(max = 100) String key, @NotNull @Size(max = 1000) String value,
                                @NotNull Long version) {
    }

    public record SettingsUpdate(@NotEmpty @Size(max = 50) List<@Valid SettingChange> changes) {
    }
}
