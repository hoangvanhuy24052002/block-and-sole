package com.blockandsole.notification;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** In-app notifications and preferences as the signed-in account sees them (D99, D100). */
public final class NotificationApi {

    private NotificationApi() {
    }

    /** {@code link}: a store path to open, or null. */
    public record NotificationView(long id, String topic, String title, String body, String link, boolean read,
                                   Instant createdAt) {
    }

    public record NotificationPage(List<NotificationView> items, long unread, int page, int pageSize, long total) {
    }

    public record UnreadCount(long unread) {
    }

    /** {@code emailOptional}: whether the email switch can be turned off for this topic. */
    public record Preference(String topic, boolean inApp, boolean email, boolean emailOptional) {
    }

    public record PreferenceInput(
            @NotBlank @Pattern(regexp = "ORDER|SUPPORT|RELEASE|DRAW", message = "Unknown topic.") String topic,
            @NotNull Boolean inApp,
            @NotNull Boolean email) {
    }

    public record PreferencesInput(@NotEmpty @Size(max = 4) List<@Valid PreferenceInput> topics) {
    }
}
