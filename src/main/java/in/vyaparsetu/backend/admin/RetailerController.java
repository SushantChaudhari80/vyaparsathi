package in.vyaparsetu.backend.admin;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import in.vyaparsetu.backend.security.AuthPrincipal;
import in.vyaparsetu.backend.security.TenantAccess;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/admin/retailers")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
public class RetailerController {

    private final JpaQueryExecutor database;
    private final PasswordEncoder passwordEncoder;
    private final TenantAccess tenantAccess;

    public RetailerController(
            JpaQueryExecutor database,
            PasswordEncoder passwordEncoder,
            TenantAccess tenantAccess) {
        this.database = database;
        this.passwordEncoder = passwordEncoder;
        this.tenantAccess = tenantAccess;
    }

    public record Create(
            @NotBlank String businessName,
            @NotBlank String mobileNumber,
            String contactName,
            String villageCity,
            String district,
            String addressLine1,
            @NotBlank @Size(min = 8) String password) {
    }

    public record Update(
            @NotBlank @Size(max = 180) String businessName,
            @NotBlank @Size(min = 8, max = 20) String mobileNumber,
            @Size(max = 150) String contactName,
            @Size(max = 120) String villageCity,
            @Size(max = 120) String district,
            @Size(max = 200) String addressLine1) {
    }

    @PostMapping
    @Transactional
    public Map<String, Object> create(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody Create request) {
        long adminId = tenantAccess.requireAdminId(principal);
        long retailerId = database.insertAndGetId(
                """
                        INSERT INTO retailers(
                            owner_admin_id,
                            business_name, contact_name, mobile_number,
                            village_city, district, address_line1
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                adminId,
                request.businessName(),
                request.contactName(),
                request.mobileNumber(),
                request.villageCity(),
                request.district(),
                request.addressLine1());

        Number roleId = (Number) database.value("SELECT id FROM roles WHERE code = 'RETAILER'");
        String fullName = request.contactName() == null || request.contactName().isBlank()
                ? request.businessName()
                : request.contactName();
        database.execute(
                """
                        INSERT INTO users(
                            role_id, retailer_id, mobile_number, full_name, password_hash
                        )
                        VALUES (?, ?, ?, ?, ?)
                        """,
                roleId.longValue(),
                retailerId,
                request.mobileNumber(),
                fullName,
                passwordEncoder.encode(request.password()));

        return Map.of("retailerId", retailerId, "message", "Retailer created");
    }

    @PutMapping("/{retailerId}")
    @Transactional
    public Map<String, Object> update(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long retailerId,
            @Valid @RequestBody Update request) {
        long adminId = tenantAccess.requireAdminId(principal);
        int updated = database.execute(
                """
                        UPDATE retailers
                        SET business_name = ?, contact_name = ?, mobile_number = ?,
                            village_city = ?, district = ?, address_line1 = ?,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = ? AND owner_admin_id = ? AND deleted_at IS NULL
                        """,
                request.businessName(),
                request.contactName(),
                request.mobileNumber(),
                request.villageCity(),
                request.district(),
                request.addressLine1(),
                retailerId,
                adminId);
        if (updated == 0) {
            throw retailerNotFound();
        }

        String fullName = request.contactName() == null
                ? request.businessName()
                : request.contactName();
        database.execute(
                """
                        UPDATE users
                        SET mobile_number = ?, full_name = ?, updated_at = CURRENT_TIMESTAMP
                        WHERE retailer_id = ?
                          AND EXISTS (
                              SELECT 1 FROM retailers
                              WHERE id = users.retailer_id AND owner_admin_id = ?
                          )
                        """,
                request.mobileNumber(),
                fullName,
                retailerId,
                adminId);

        return Map.of("retailerId", retailerId, "message", "Retailer updated");
    }

    @PatchMapping("/{retailerId}/reactivate")
    @Transactional
    public Map<String, Object> reactivate(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long retailerId) {
        long adminId = tenantAccess.requireAdminId(principal);
        int updated = database.execute(
                """
                        UPDATE retailers
                        SET is_active = TRUE, deleted_at = NULL,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = ? AND owner_admin_id = ? AND deleted_at IS NOT NULL
                        """,
                retailerId,
                adminId);
        if (updated == 0) {
            throw retailerNotFound();
        }

        database.execute(
                """
                        UPDATE users
                        SET is_active = TRUE, updated_at = CURRENT_TIMESTAMP
                        WHERE retailer_id = ?
                          AND EXISTS (
                              SELECT 1 FROM retailers
                              WHERE id = users.retailer_id AND owner_admin_id = ?
                          )
                        """,
                retailerId,
                adminId);

        return Map.of("retailerId", retailerId, "message", "Retailer reactivated");
    }

    @DeleteMapping("/{retailerId}")
    @Transactional
    public Map<String, Object> delete(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long retailerId) {
        long adminId = tenantAccess.requireAdminId(principal);
        int updated = database.execute(
                """
                        UPDATE retailers
                        SET is_active = FALSE, deleted_at = CURRENT_TIMESTAMP,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = ? AND owner_admin_id = ? AND deleted_at IS NULL
                        """,
                retailerId,
                adminId);
        if (updated == 0) {
            throw retailerNotFound();
        }

        database.execute(
                """
                        UPDATE users
                        SET is_active = FALSE, updated_at = CURRENT_TIMESTAMP
                        WHERE retailer_id = ?
                          AND EXISTS (
                              SELECT 1 FROM retailers
                              WHERE id = users.retailer_id AND owner_admin_id = ?
                          )
                        """,
                retailerId,
                adminId);
        database.execute(
                """
                        UPDATE refresh_tokens
                        SET revoked_at = CURRENT_TIMESTAMP
                        WHERE revoked_at IS NULL
                          AND user_id IN (
                              SELECT id FROM users
                              WHERE retailer_id = ?
                                AND EXISTS (
                                    SELECT 1 FROM retailers
                                    WHERE id = users.retailer_id AND owner_admin_id = ?
                                )
                          )
                        """,
                retailerId,
                adminId);

        return Map.of("retailerId", retailerId, "message", "Retailer deactivated");
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal AuthPrincipal principal) {
        List<Object[]> rows = database.query(
                """
                        SELECT id, business_name, contact_name, mobile_number,
                               village_city, district, is_active
                        FROM retailers
                        WHERE owner_admin_id = ?
                        ORDER BY business_name
                        """,
                tenantAccess.requireAdminId(principal));
        List<Map<String, Object>> retailers = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            Map<String, Object> retailer = new LinkedHashMap<>();
            retailer.put("id", ((Number) row[0]).longValue());
            retailer.put("businessName", row[1]);
            retailer.put("contactName", Objects.toString(row[2], ""));
            retailer.put("mobileNumber", row[3]);
            retailer.put("villageCity", Objects.toString(row[4], ""));
            retailer.put("district", Objects.toString(row[5], ""));
            retailer.put("active", row[6]);
            retailers.add(retailer);
        }
        return retailers;
    }

    private static ResponseStatusException retailerNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Retailer not found");
    }
}
