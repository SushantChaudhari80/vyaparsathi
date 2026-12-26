package in.vyaparsetu.backend.admin;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import in.vyaparsetu.backend.security.TenantAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RetailerControllerTest {

    private static final long RETAILER_ID = 23L;

    private JpaQueryExecutor database;
    private RetailerController controller;

    @BeforeEach
    void setUp() {
        database = mock(JpaQueryExecutor.class);
        controller = new RetailerController(
                database,
                mock(PasswordEncoder.class),
                mock(TenantAccess.class));
    }

    @Test
    void updateChangesRetailerAndLinkedUserProfile() {
        when(database.execute(anyString(), any(Object[].class))).thenReturn(1);

        controller.update(
                null,
                RETAILER_ID,
                new RetailerController.Update(
                        "Updated Shop",
                        "9888888888",
                        "Retailer Name",
                        "Ahmednagar",
                        "Ahilyanagar",
                        "Main Road"));

        verify(database).execute(
                contains("UPDATE retailers"),
                any(Object[].class));
        verify(database).execute(
                contains("UPDATE users"),
                any(Object[].class));
    }

    @Test
    void deleteDeactivatesRetailerAndRelatedAccess() {
        when(database.execute(anyString(), any(Object[].class))).thenReturn(1);

        controller.delete(null, RETAILER_ID);

        verify(database).execute(contains("UPDATE retailers"), any(Object[].class));
        verify(database).execute(contains("UPDATE users"), any(Object[].class));
        verify(database).execute(contains("UPDATE refresh_tokens"), any(Object[].class));
    }

    @Test
    void reactivateRestoresRetailerAndLinkedAccounts() {
        when(database.execute(anyString(), any(Object[].class))).thenReturn(1);

        controller.reactivate(null, RETAILER_ID);

        verify(database).execute(contains("UPDATE retailers"), any(Object[].class));
        verify(database).execute(contains("UPDATE users"), any(Object[].class));
    }

    @Test
    void listIncludesInactiveRetailersAndTheirInactiveStatus() {
        when(database.query(anyString(), any(Object[].class))).thenReturn(
                java.util.List.<Object[]>of(new Object[]{
                        RETAILER_ID, "Inactive Shop", null, "9888888888", null, null, false
                }));

        var retailers = controller.list(null);

        assertEquals(1, retailers.size());
        assertEquals(RETAILER_ID, retailers.get(0).get("id"));
        assertEquals(false, retailers.get(0).get("active"));
        verify(database).query(
                argThat(sql -> sql.contains("FROM retailers")
                        && sql.contains("owner_admin_id = ?")
                        && !sql.contains("deleted_at IS NULL")),
                any(Object[].class));
    }

    @Test
    void updateReturnsNotFoundForUnknownRetailer() {
        when(database.execute(contains("UPDATE retailers"), any(Object[].class))).thenReturn(0);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> controller.update(
                        null,
                        RETAILER_ID,
                        new RetailerController.Update(
                                "Updated Shop",
                                "9888888888",
                                null,
                                null,
                                null,
                                null)));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
    }
}
