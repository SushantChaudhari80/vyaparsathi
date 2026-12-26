package in.vyaparsetu.backend.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.vyaparsetu.backend.notifications.NotificationInboxStore;
import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import in.vyaparsetu.backend.security.AuthPrincipal;
import in.vyaparsetu.backend.security.TenantAccess;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

class CatalogControllerTest {

    private static final long PRODUCT_ID = 17L;

    private JpaQueryExecutor database;
    private NotificationInboxStore notificationInbox;
    private CatalogController controller;
    private TenantAccess tenantAccess;

    @BeforeEach
    void setUp() {
        database = mock(JpaQueryExecutor.class);
        notificationInbox = mock(NotificationInboxStore.class);
        when(database.value(anyString(), any(Object[].class))).thenReturn(1L);
        tenantAccess = mock(TenantAccess.class);
        when(tenantAccess.requireAdminId(null)).thenReturn(1L);
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        controller = new CatalogController(
                database,
                new ObjectMapper(),
                validator,
                notificationInbox,
                tenantAccess);
        when(database.query(contains("FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.<Object[]>of(new Object[]{new BigDecimal("12.50")}));
        when(database.execute(anyString(), any(Object[].class))).thenReturn(1);
    }

    @Test
    void priceChangeCreatesProductPriceNotification() {
        controller.updateProduct(
                null,
                PRODUCT_ID,
                """
                        {
                          "categoryId": 2,
                          "unitId": 1,
                          "productName": "Rice",
                          "sellingPrice": 15.00
                        }
                        """,
                null);

        verify(database).insertAndGetId(contains("PRODUCT_PRICE_UPDATED"), any(Object[].class));
        verify(notificationInbox).addProductPriceUpdate(
                anyLong(),
                anyLong(),
                anyString(),
                anyString(),
                anyLong());
    }

    @Test
    void editsToOtherFieldsDoNotNotifyWhenPriceIsUnchanged() {
        controller.updateProduct(
                null,
                PRODUCT_ID,
                """
                        {
                          "categoryId": 3,
                          "unitId": 1,
                          "productName": "Updated rice name",
                          "description": "Updated description",
                          "sellingPrice": 12.500
                        }
                        """,
                null);

        verify(database, never())
                .insertAndGetId(contains("PRODUCT_PRICE_UPDATED"), any(Object[].class));
        verify(notificationInbox, never())
                .addProductPriceUpdate(
                        anyLong(),
                        anyLong(),
                        anyString(),
                        anyString(),
                        anyLong());
    }

    @Test
    void productListIsFilteredToTheAuthenticatedAdminTenant() {
        AuthPrincipal principal = new AuthPrincipal(41L, "9999999999", "ADMIN", null);
        when(tenantAccess.requireAdminId(principal)).thenReturn(41L);
        when(database.query(anyString(), any(Object[].class))).thenReturn(List.of());

        controller.products(principal, null, null);

        verify(database).query(
                org.mockito.ArgumentMatchers.argThat(sql ->
                        sql.contains("p.owner_admin_id = ?")),
                any(Object[].class));
    }
}
