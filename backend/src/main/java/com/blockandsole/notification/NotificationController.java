package com.blockandsole.notification;

import com.blockandsole.auth.CurrentUser;
import com.blockandsole.notification.NotificationApi.NotificationPage;
import com.blockandsole.notification.NotificationApi.Preference;
import com.blockandsole.notification.NotificationApi.PreferencesInput;
import com.blockandsole.notification.NotificationApi.UnreadCount;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in account's notifications and notification preferences. Another account's notification is a 404. */
@RestController
@RequestMapping("/api/v1/account")
@PreAuthorize("hasAuthority('account.manage')")
@Tag(name = "Notifications")
class NotificationController {

    static final int MAX_PAGE_SIZE = 50;

    private final InAppNotificationService notifications;

    NotificationController(InAppNotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/notifications")
    ResponseEntity<NotificationPage> list(@RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "20") int pageSize) {
        return noStore(notifications.list(CurrentUser.id(), Math.max(1, page), Math.min(MAX_PAGE_SIZE, Math.max(1, pageSize))));
    }

    @GetMapping("/notifications/unread")
    ResponseEntity<UnreadCount> unread() {
        return noStore(new UnreadCount(notifications.unread(CurrentUser.id())));
    }

    @PostMapping("/notifications/{id}/read")
    ResponseEntity<UnreadCount> read(@PathVariable long id) {
        notifications.markRead(CurrentUser.id(), id);
        return noStore(new UnreadCount(notifications.unread(CurrentUser.id())));
    }

    @PostMapping("/notifications/read-all")
    ResponseEntity<UnreadCount> readAll() {
        notifications.markAllRead(CurrentUser.id());
        return noStore(new UnreadCount(0));
    }

    @GetMapping("/notification-preferences")
    ResponseEntity<List<Preference>> preferences() {
        return noStore(notifications.preferences(CurrentUser.id()));
    }

    @PutMapping("/notification-preferences")
    ResponseEntity<List<Preference>> update(@Valid @RequestBody PreferencesInput body) {
        return noStore(notifications.update(CurrentUser.id(), body.topics()));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
