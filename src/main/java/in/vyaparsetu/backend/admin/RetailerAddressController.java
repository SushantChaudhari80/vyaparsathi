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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
public class RetailerAddressController {

    private final JpaQueryExecutor database;
    private final TenantAccess tenantAccess;

    public RetailerAddressController(JpaQueryExecutor database, TenantAccess tenantAccess) {
        this.database = database;
        this.tenantAccess = tenantAccess;
    }

    public record AddressRequest(
            String addressLabel,
            String contactName,
            @Size(min = 8) String mobileNumber,
            @NotBlank String addressLine1,
            String addressLine2,
            @NotBlank String villageCity,
            String taluka,
            @NotBlank String district,
            String state,
            String pincode,
            Boolean isDefault) {
    }

    @GetMapping("/retailer/addresses")
    @PreAuthorize("hasRole('RETAILER')")
    public List<Map<String, Object>> retailerAddresses(
            @AuthenticationPrincipal AuthPrincipal principal) {
        return listAddresses(requireRetailerId(principal));
    }

    @GetMapping("/retailer/addresses/{addressId}")
    @PreAuthorize("hasRole('RETAILER')")
    public Map<String, Object> retailerAddress(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long addressId) {
        return getAddress(requireRetailerId(principal), addressId);
    }

    @PostMapping("/retailer/addresses")
    @PreAuthorize("hasRole('RETAILER')")
    @Transactional
    public Map<String, Object> createRetailerAddress(
            @AuthenticationPrincipal AuthPrincipal principal,
            @Valid @RequestBody AddressRequest request) {
        return createAddress(requireRetailerId(principal), request);
    }

    @PutMapping("/retailer/addresses/{addressId}")
    @PreAuthorize("hasRole('RETAILER')")
    @Transactional
    public Map<String, Object> updateRetailerAddress(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long addressId,
            @Valid @RequestBody AddressRequest request) {
        return updateAddress(requireRetailerId(principal), addressId, request);
    }

    @DeleteMapping("/retailer/addresses/{addressId}")
    @PreAuthorize("hasRole('RETAILER')")
    @Transactional
    public Map<String, Object> deleteRetailerAddress(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long addressId) {
        return deactivateAddress(requireRetailerId(principal), addressId);
    }

    @GetMapping("/admin/retailers/{retailerId}/addresses")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Map<String, Object>> adminAddresses(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long retailerId) {
        ensureRetailerExists(principal, retailerId);
        return listAddresses(retailerId);
    }

    @GetMapping("/admin/retailers/{retailerId}/addresses/{addressId}")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> adminAddress(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long retailerId,
            @PathVariable long addressId) {
        ensureRetailerExists(principal, retailerId);
        return getAddress(retailerId, addressId);
    }

    @PostMapping("/admin/retailers/{retailerId}/addresses")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, Object> createAdminAddress(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long retailerId,
            @Valid @RequestBody AddressRequest request) {
        ensureRetailerExists(principal, retailerId);
        return createAddress(retailerId, request);
    }

    @PutMapping("/admin/retailers/{retailerId}/addresses/{addressId}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, Object> updateAdminAddress(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long retailerId,
            @PathVariable long addressId,
            @Valid @RequestBody AddressRequest request) {
        ensureRetailerExists(principal, retailerId);
        return updateAddress(retailerId, addressId, request);
    }

    @DeleteMapping("/admin/retailers/{retailerId}/addresses/{addressId}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, Object> deleteAdminAddress(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long retailerId,
            @PathVariable long addressId) {
        ensureRetailerExists(principal, retailerId);
        return deactivateAddress(retailerId, addressId);
    }

    private List<Map<String, Object>> listAddresses(long retailerId) {
        List<Object[]> rows = database.query(
                """
                        SELECT id, retailer_id, address_label, contact_name, mobile_number,
                               address_line1, address_line2, village_city, taluka, district,
                               state, pincode, is_default, is_active, created_at, updated_at
                        FROM retailer_addresses
                        WHERE retailer_id = ? AND is_active = TRUE
                        ORDER BY is_default DESC, created_at DESC, id DESC
                        """,
                retailerId);
        List<Map<String, Object>> addresses = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            addresses.add(toAddress(row));
        }
        return addresses;
    }

    private Map<String, Object> getAddress(long retailerId, long addressId) {
        List<Object[]> rows = database.query(
                """
                        SELECT id, retailer_id, address_label, contact_name, mobile_number,
                               address_line1, address_line2, village_city, taluka, district,
                               state, pincode, is_default, is_active, created_at, updated_at
                        FROM retailer_addresses
                        WHERE id = ? AND retailer_id = ? AND is_active = TRUE
                        """,
                addressId,
                retailerId);
        if (rows.isEmpty()) {
            throw addressNotFound();
        }
        return toAddress(rows.get(0));
    }

    private Map<String, Object> createAddress(long retailerId, AddressRequest request) {
        boolean isDefault = Boolean.TRUE.equals(request.isDefault());
        if (isDefault) {
            clearDefaultAddress(retailerId, null);
        }
        long id = database.insertAndGetId(
                """
                        INSERT INTO retailer_addresses(
                            retailer_id, address_label, contact_name, mobile_number,
                            address_line1, address_line2, village_city, taluka, district,
                            state, pincode, is_default
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                retailerId,
                defaultAddressLabel(request.addressLabel()),
                request.contactName(),
                request.mobileNumber(),
                request.addressLine1(),
                request.addressLine2(),
                request.villageCity(),
                request.taluka(),
                request.district(),
                defaultState(request.state()),
                request.pincode(),
                isDefault);
        return Map.of("id", id, "message", "Address created");
    }

    private Map<String, Object> updateAddress(
            long retailerId,
            long addressId,
            AddressRequest request) {
        if (Boolean.TRUE.equals(request.isDefault())) {
            clearDefaultAddress(retailerId, addressId);
        }
        int updated = database.execute(
                """
                        UPDATE retailer_addresses
                        SET address_label = ?, contact_name = ?, mobile_number = ?,
                            address_line1 = ?, address_line2 = ?, village_city = ?,
                            taluka = ?, district = ?, state = ?, pincode = ?, is_default = ?
                        WHERE id = ? AND retailer_id = ? AND is_active = TRUE
                        """,
                defaultAddressLabel(request.addressLabel()),
                request.contactName(),
                request.mobileNumber(),
                request.addressLine1(),
                request.addressLine2(),
                request.villageCity(),
                request.taluka(),
                request.district(),
                defaultState(request.state()),
                request.pincode(),
                Boolean.TRUE.equals(request.isDefault()),
                addressId,
                retailerId);
        if (updated == 0) {
            throw addressNotFound();
        }
        return Map.of("id", addressId, "message", "Address updated");
    }

    private Map<String, Object> deactivateAddress(long retailerId, long addressId) {
        int updated = database.execute(
                """
                        UPDATE retailer_addresses
                        SET is_active = FALSE, is_default = FALSE
                        WHERE id = ? AND retailer_id = ? AND is_active = TRUE
                        """,
                addressId,
                retailerId);
        if (updated == 0) {
            throw addressNotFound();
        }
        return Map.of("id", addressId, "message", "Address deleted");
    }

    private void clearDefaultAddress(long retailerId, Long exceptAddressId) {
        database.execute(
                """
                        UPDATE retailer_addresses
                        SET is_default = FALSE
                        WHERE retailer_id = ? AND is_active = TRUE AND is_default = TRUE
                          AND (CAST(? AS BIGINT) IS NULL OR id <> ?)
                        """,
                retailerId,
                exceptAddressId,
                exceptAddressId);
    }

    private void ensureRetailerExists(AuthPrincipal principal, long retailerId) {
        tenantAccess.requireOwnedRetailer(
                tenantAccess.requireAdminId(principal),
                retailerId);
    }

    private static long requireRetailerId(AuthPrincipal principal) {
        if (principal == null || principal.retailerId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Retailer account is not linked");
        }
        return principal.retailerId();
    }

    private static Map<String, Object> toAddress(Object[] row) {
        Map<String, Object> address = new LinkedHashMap<>();
        address.put("id", ((Number) row[0]).longValue());
        address.put("retailerId", ((Number) row[1]).longValue());
        address.put("addressLabel", row[2]);
        address.put("contactName", row[3]);
        address.put("mobileNumber", row[4]);
        address.put("addressLine1", row[5]);
        address.put("addressLine2", row[6]);
        address.put("villageCity", row[7]);
        address.put("taluka", row[8]);
        address.put("district", row[9]);
        address.put("state", row[10]);
        address.put("pincode", row[11]);
        address.put("isDefault", row[12]);
        address.put("isActive", row[13]);
        address.put("createdAt", row[14]);
        address.put("updatedAt", row[15]);
        return address;
    }

    private static String defaultAddressLabel(String addressLabel) {
        return addressLabel == null || addressLabel.isBlank() ? "Default" : addressLabel;
    }

    private static String defaultState(String state) {
        return state == null || state.isBlank() ? "Maharashtra" : state;
    }

    private static ResponseStatusException addressNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Address not found");
    }
}
