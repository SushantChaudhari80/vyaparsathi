package in.vyaparsetu.backend.notifications;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import in.vyaparsetu.backend.security.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnnouncementControllerTest {

    private JpaQueryExecutor database;
    private NotificationInboxStore notificationInbox;
    private AnnouncementController controller;

    @BeforeEach
    void setUp() {
        database = mock(JpaQueryExecutor.class);
        notificationInbox = mock(NotificationInboxStore.class);
        controller = new AnnouncementController(database, notificationInbox);
    }

    @Test
    void publishStoresAnnouncementAndQueuesDelivery() {
        when(database.insertAndGetId(anyString(), any(Object[].class)))
                .thenReturn(51L, 83L);
        when(notificationInbox.addAnnouncement(83L, 51L)).thenReturn(4);

        var response = controller.publish(
                new AuthPrincipal(2L, "9999999999", "ADMIN", null),
                new AnnouncementController.PublishRequest("Offer", "Special pricing this week"));

        assertEquals(201, response.getStatusCode().value());
        assertEquals(4, response.getBody().get("recipientCount"));
        verify(notificationInbox).addAnnouncement(83L, 51L);
    }
}
