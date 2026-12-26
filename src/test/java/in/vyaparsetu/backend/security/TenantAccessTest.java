package in.vyaparsetu.backend.security;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantAccessTest {

    @Test
    void adminUsesTheirOwnUserIdAsTenantId() {
        JpaQueryExecutor database = mock(JpaQueryExecutor.class);
        TenantAccess tenantAccess = new TenantAccess(database);

        long tenantId = tenantAccess.requireAdminId(
                new AuthPrincipal(17L, "9999999999", "ADMIN", null));

        assertEquals(17L, tenantId);
        org.mockito.Mockito.verifyNoInteractions(database);
    }

    @Test
    void retailerTenantComesFromItsDatabaseOwnedRetailer() {
        JpaQueryExecutor database = mock(JpaQueryExecutor.class);
        when(database.value("SELECT owner_admin_id FROM retailers WHERE id = ?", 23L))
                .thenReturn(17L);
        TenantAccess tenantAccess = new TenantAccess(database);

        long tenantId = tenantAccess.requireAdminId(
                new AuthPrincipal(29L, "9888888888", "RETAILER", 23L));

        assertEquals(17L, tenantId);
        verify(database).value("SELECT owner_admin_id FROM retailers WHERE id = ?", 23L);
    }
}
