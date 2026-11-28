package in.vyaparsetu.backend.admin;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

    public RetailerController(JpaQueryExecutor database, PasswordEncoder passwordEncoder) {
        this.database = database;
        this.passwordEncoder = passwordEncoder;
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

    @PostMapping
    @Transactional
    public Map<String, Object> create(@Valid @RequestBody Create request) {
        long retailerId = database.insertAndGetId(
                """
                        INSERT INTO retailers(
                            business_name, contact_name, mobile_number,
                            village_city, district, address_line1
                        )
                        VALUES (?, ?, ?, ?, ?, ?)
                        """,
                request.businessName(),
                request.contactName(),
                request.mobileNumber(),
                request.villageCity(),
                request.district(),
                request.addressLine1());

        Number roleId = (Number) database.value("SELECT id FROM roles WHERE code = 'RETAILER'");
        String fullName = request.contactName() == null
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

    @GetMapping
    public List<Map<String, Object>> list() {
        List<Object[]> rows = database.query(
                """
                        SELECT id, business_name, contact_name, mobile_number,
                               village_city, district, is_active
                        FROM retailers
                        WHERE deleted_at IS NULL
                        ORDER BY business_name
                        """);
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
}
