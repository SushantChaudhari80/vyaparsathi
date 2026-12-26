package in.vyaparsetu.backend.admin;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/setup")
public class BootstrapController {

    private final JpaQueryExecutor database;
    private final PasswordEncoder passwordEncoder;
    private final String secret;

    public BootstrapController(
            JpaQueryExecutor database,
            PasswordEncoder passwordEncoder,
            @Value("${app.bootstrap-secret:}") String secret) {
        this.database = database;
        this.passwordEncoder = passwordEncoder;
        this.secret = secret;
    }

    public record Admin(
            @NotBlank String mobileNumber,
            @NotBlank String fullName,
            @Size(min = 8) String password) {
    }

    @PostMapping("/bootstrap-admin")
    @Transactional
    public Map<String, String> create(
            @RequestHeader("X-Bootstrap-Secret") String suppliedSecret,
            @Valid @RequestBody Admin admin) {
        if (secret.isBlank()
                || !MessageDigest.isEqual(
                        secret.getBytes(StandardCharsets.UTF_8),
                        suppliedSecret.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        database.query("SELECT pg_advisory_xact_lock(610743223)");
        Number adminCount = (Number) database.value(
                """
                        SELECT COUNT(*)
                        FROM users u
                        JOIN roles r ON r.id = u.role_id
                        WHERE r.code = 'ADMIN'
                        """);
        if (adminCount.longValue() > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Admin already exists");
        }

        Number roleId = (Number) database.value("SELECT id FROM roles WHERE code = 'ADMIN'");
        database.execute(
                """
                        INSERT INTO users(role_id, mobile_number, full_name, password_hash)
                        VALUES (?, ?, ?, ?)
                        """,
                roleId.longValue(),
                admin.mobileNumber(),
                admin.fullName(),
                passwordEncoder.encode(admin.password()));
        database.execute(
                """
                        UPDATE retailers
                        SET owner_admin_id = (
                            SELECT id FROM users WHERE mobile_number = ?
                        )
                        WHERE owner_admin_id IS NULL
                        """,
                admin.mobileNumber());
        database.execute(
                """
                        UPDATE product_categories
                        SET owner_admin_id = (
                            SELECT id FROM users WHERE mobile_number = ?
                        )
                        WHERE owner_admin_id IS NULL
                        """,
                admin.mobileNumber());
        database.execute(
                """
                        UPDATE products
                        SET owner_admin_id = (
                            SELECT id FROM users WHERE mobile_number = ?
                        )
                        WHERE owner_admin_id IS NULL
                        """,
                admin.mobileNumber());

        return Map.of("message", "Initial admin created. Remove bootstrap secret now.");
    }
}
