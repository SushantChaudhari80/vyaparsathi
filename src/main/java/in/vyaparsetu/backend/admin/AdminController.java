package in.vyaparsetu.backend.admin;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/admins")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
public class AdminController {

    private final JpaQueryExecutor database;
    private final PasswordEncoder passwordEncoder;

    public AdminController(JpaQueryExecutor database, PasswordEncoder passwordEncoder) {
        this.database = database;
        this.passwordEncoder = passwordEncoder;
    }

    public record Create(
            @NotBlank @Size(min = 8, max = 20) String mobileNumber,
            @NotBlank @Size(max = 150) String fullName,
            @NotBlank @Size(min = 8) String password) {
    }

    @PostMapping
    @Transactional
    public Map<String, String> create(@Valid @RequestBody Create request) {
        Number roleId = (Number) database.value("SELECT id FROM roles WHERE code = 'ADMIN'");
        database.execute(
                """
                        INSERT INTO users(role_id, mobile_number, full_name, password_hash)
                        VALUES (?, ?, ?, ?)
                        """,
                roleId.longValue(),
                request.mobileNumber(),
                request.fullName(),
                passwordEncoder.encode(request.password()));
        return Map.of("message", "Admin created");
    }
}
