package in.vyaparsetu.backend.notifications;

import in.vyaparsetu.backend.notifications.NotificationInboxStore.NotificationItem;
import in.vyaparsetu.backend.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/notifications")
@PreAuthorize("hasAnyRole('ADMIN', 'RETAILER')")
@SecurityRequirement(name = "bearerAuth")
public class NotificationController {

    private static final int MAX_LIMIT = 100;

    private final NotificationInboxStore store;

    public NotificationController(NotificationInboxStore store) {
        this.store = store;
    }

    @GetMapping
    public NotificationPage list(
            @AuthenticationPrincipal AuthPrincipal principal,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "false") boolean unreadOnly) {
        validatePagination(limit, offset);
        List<NotificationItem> items = store.listForUser(
                principal.userId(),
                limit,
                offset,
                unreadOnly);
        return new NotificationPage(
                items,
                store.countForUser(principal.userId(), unreadOnly),
                store.countForUser(principal.userId(), true),
                limit,
                offset);
    }

    @PatchMapping("/{notificationId}/read")
    public Map<String, Object> markRead(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long notificationId) {
        if (store.markRead(principal.userId(), notificationId) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification not found");
        }
        return Map.of("notificationId", notificationId, "read", true);
    }

    @PatchMapping("/read-all")
    public Map<String, Integer> markAllRead(
            @AuthenticationPrincipal AuthPrincipal principal) {
        int updated = store.markAllRead(principal.userId());
        return Map.of("updatedCount", updated);
    }

    private static void validatePagination(int limit, int offset) {
        if (limit < 1 || limit > MAX_LIMIT || offset < 0) {
            throw new IllegalArgumentException(
                    "limit must be between 1 and 100 and offset must be non-negative");
        }
    }

    public record NotificationPage(
            List<NotificationItem> items,
            long total,
            long unreadCount,
            int limit,
            int offset) {
    }
}
