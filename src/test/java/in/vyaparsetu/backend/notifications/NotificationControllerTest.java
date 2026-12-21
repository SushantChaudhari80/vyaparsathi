package in.vyaparsetu.backend.notifications;

import in.vyaparsetu.backend.security.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationControllerTest {

    private static final long USER_ID = 41L;

    private NotificationInboxStore store;
    private NotificationController controller;

    @BeforeEach
    void setUp() {
        store = mock(NotificationInboxStore.class);
        controller = new NotificationController(store);
    }

    @Test
    void listUsesAuthenticatedUserForInboxScope() {
        AuthPrincipal principal = new AuthPrincipal(USER_ID, "9888888888", "RETAILER", 7L);
        when(store.listForUser(USER_ID, 20, 0, false)).thenReturn(List.of());
        when(store.countForUser(USER_ID, false)).thenReturn(0L);
        when(store.countForUser(USER_ID, true)).thenReturn(0L);

        controller.list(principal, 20, 0, false);

        verify(store).listForUser(USER_ID, 20, 0, false);
    }

    @Test
    void listRejectsInvalidPagination() {
        assertThrows(
                IllegalArgumentException.class,
                () -> controller.list(
                        new AuthPrincipal(USER_ID, "9888888888", "ADMIN", null),
                        101,
                        0,
                        false));
    }
}
