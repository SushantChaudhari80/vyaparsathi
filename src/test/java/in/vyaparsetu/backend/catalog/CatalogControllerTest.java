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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

    @Test
    void adminCategoryListIsTenantScopedAndIncludesInactiveCategories() {
        AuthPrincipal principal = new AuthPrincipal(41L, "9999999999", "ADMIN", null);
        when(tenantAccess.requireAdminId(principal)).thenReturn(41L);
        when(database.query(anyString(), any(Object[].class))).thenReturn(
                List.<Object[]>of(new Object[]{3L, null, "Feed", null, false}));

        List<java.util.Map<String, Object>> categories = controller.adminCategories(principal);

        assertEquals(1, categories.size());
        assertEquals(false, categories.get(0).get("active"));
        verify(database).query(
                org.mockito.ArgumentMatchers.argThat(sql ->
                        sql.contains("WHERE owner_admin_id = ?")
                                && !sql.contains("is_active = TRUE")),
                any(Object[].class));
    }

    @Test
    void categoryUpdateIsScopedToTheAuthenticatedAdmin() {
        AuthPrincipal principal = new AuthPrincipal(41L, "9999999999", "ADMIN", null);
        when(tenantAccess.requireAdminId(principal)).thenReturn(41L);

        controller.updateCategory(
                principal,
                3L,
                new CatalogController.Category("Updated feed", 0L, "Description"));

        verify(database).execute(
                org.mockito.ArgumentMatchers.argThat(sql ->
                        sql.startsWith("UPDATE product_categories")
                                && sql.contains("WHERE id = ? AND owner_admin_id = ?")),
                any(Object[].class));
    }

    @Test
    void categoryWithProductsCannotBeDeleted() {
        when(database.value(contains("FROM products"), any(Object[].class))).thenReturn(1L);

        assertThrows(
                IllegalArgumentException.class,
                () -> controller.deleteCategory(null, 3L));

        verify(database, never()).execute(
                contains("DELETE FROM product_categories"),
                any(Object[].class));
    }

    @Test
    void unusedCategoryCanBeDeletedWithinItsAdminTenant() {
        AuthPrincipal principal = new AuthPrincipal(41L, "9999999999", "ADMIN", null);
        when(tenantAccess.requireAdminId(principal)).thenReturn(41L);
        when(database.value(contains("FROM products"), any(Object[].class))).thenReturn(0L);
        when(database.value(contains("WHERE parent_id = ?"), any(Object[].class))).thenReturn(0L);

        controller.deleteCategory(principal, 3L);

        verify(database).execute(
                contains("DELETE FROM product_categories WHERE id = ? AND owner_admin_id = ?"),
                any(Object[].class));
    }
}
