package in.vyaparsetu.backend.notifications;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import in.vyaparsetu.backend.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/announcements")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
public class AnnouncementController {

    private final JpaQueryExecutor database;
    private final NotificationInboxStore notificationInbox;

    public AnnouncementController(
            JpaQueryExecutor database,
            NotificationInboxStore notificationInbox) {
        this.database = database;
        this.notificationInbox = notificationInbox;
    }

    public record PublishRequest(
            @NotBlank @Size(max = 120) String title,
            @NotBlank @Size(max = 2000) String body) {
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Map<String, Object>> publish(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody PublishRequest request) {
        long announcementId = database.insertAndGetId(
                """
                        INSERT INTO announcements(title, body, created_by)
                        VALUES (?, ?, ?)
                        """,
                request.title(),
                request.body(),
                principal.userId());
        long outboxId = database.insertAndGetId(
                """
                        INSERT INTO notification_outbox(
                            event_type, aggregate_type, aggregate_id, payload
                        )
                        VALUES (
                            'ANNOUNCEMENT', 'ANNOUNCEMENT', ?,
                            jsonb_build_object(
                                'announcementId', ?, 'title', ?, 'body', ?
                            )
                        )
                        """,
                announcementId,
                announcementId,
                request.title(),
                request.body());
        int recipientCount = notificationInbox.addAnnouncement(outboxId, announcementId);

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "announcementId", announcementId,
                "title", request.title(),
                "body", request.body(),
                "recipientCount", recipientCount,
                "message", "Announcement published"));
    }
}
