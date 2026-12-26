package in.vyaparsetu.backend.security;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class TenantAccess {

    private final JpaQueryExecutor database;

    public TenantAccess(JpaQueryExecutor database) {
        this.database = database;
    }

    public long requireAdminId(AuthPrincipal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if ("ADMIN".equals(principal.role())) {
            return principal.userId();
        }
        if ("RETAILER".equals(principal.role()) && principal.retailerId() != null) {
            Object ownerId = database.value(
                    "SELECT owner_admin_id FROM retailers WHERE id = ?",
                    principal.retailerId());
            if (ownerId instanceof Number number) {
                return number.longValue();
            }
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Tenant account is not linked");
    }

    public void requireOwnedRetailer(long adminId, long retailerId) {
        Number count = (Number) database.value(
                """
                        SELECT COUNT(*)
                        FROM retailers
                        WHERE id = ? AND owner_admin_id = ? AND deleted_at IS NULL
                        """,
                retailerId,
                adminId);
        if (count.longValue() == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Retailer not found");
        }
    }
}
