package in.vyaparsetu.backend.auth;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import in.vyaparsetu.backend.security.JwtService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final JpaQueryExecutor database;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final long refreshDays;

    public AuthController(
            JpaQueryExecutor database,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            @Value("${app.jwt.refresh-token-days:14}") long refreshDays) {
        this.database = database;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshDays = refreshDays;
    }

    public record Login(@NotBlank String mobileNumber, @NotBlank String password) {
    }

    public record Refresh(@NotBlank String refreshToken) {
    }

    @PostMapping("/login")
    @Transactional
    public Map<String, Object> login(@Valid @RequestBody Login request) {
        List<Object[]> rows = database.query(
                """
                        SELECT u.id, u.mobile_number, u.full_name, u.password_hash,
                               u.is_active, u.retailer_id, ro.code
                        FROM users u
                        JOIN roles ro ON ro.id = u.role_id
                        WHERE u.mobile_number = ?
                        """,
                request.mobileNumber());

        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Invalid mobile number or password");
        }

        Object[] userRecord = rows.get(0);
        long userId = number(userRecord[0]).longValue();
        String mobileNumber = (String) userRecord[1];
        String fullName = (String) userRecord[2];
        String passwordHash = (String) userRecord[3];
        boolean active = (boolean) userRecord[4];
        Long retailerId = nullableLong(userRecord[5]);
        String role = (String) userRecord[6];

        if (!active || !passwordEncoder.matches(request.password(), passwordHash)) {
            throw new IllegalArgumentException("Invalid mobile number or password");
        }

        String refreshToken = generateRefreshToken();
        database.execute(
                "INSERT INTO refresh_tokens(user_id, token_hash, expires_at) VALUES (?, ?, ?)",
                userId,
                hash(refreshToken),
                OffsetDateTime.now().plusDays(refreshDays));

        Map<String, Object> user = new LinkedHashMap<>();
        user.put("id", userId);
        user.put("mobileNumber", mobileNumber);
        user.put("fullName", fullName);
        user.put("role", role);
        user.put("retailerId", retailerId);

        return Map.of(
                "accessToken", jwtService.create(userId, mobileNumber, role, retailerId),
                "refreshToken", refreshToken,
                "tokenType", "Bearer",
                "user", user);
    }

    @PostMapping("/refresh")
    @Transactional
    public Map<String, String> refresh(@Valid @RequestBody Refresh request) {
        List<Object[]> rows = database.query(
                """
                        SELECT rt.id, u.id, u.mobile_number, u.retailer_id,
                               ro.code, u.is_active
                        FROM refresh_tokens rt
                        JOIN users u ON u.id = rt.user_id
                        JOIN roles ro ON ro.id = u.role_id
                        WHERE rt.token_hash = ?
                          AND rt.revoked_at IS NULL
                          AND rt.expires_at > CURRENT_TIMESTAMP
                        """,
                hash(request.refreshToken()));

        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Refresh token invalid or expired");
        }

        Object[] token = rows.get(0);
        long tokenId = number(token[0]).longValue();
        long userId = number(token[1]).longValue();
        String mobileNumber = (String) token[2];
        Long retailerId = nullableLong(token[3]);
        String role = (String) token[4];

        if (!(boolean) token[5]) {
            throw new IllegalArgumentException("Refresh token invalid or expired");
        }

        database.execute(
                "UPDATE refresh_tokens SET revoked_at = CURRENT_TIMESTAMP WHERE id = ?",
                tokenId);

        String nextRefreshToken = generateRefreshToken();
        database.execute(
                "INSERT INTO refresh_tokens(user_id, token_hash, expires_at) VALUES (?, ?, ?)",
                userId,
                hash(nextRefreshToken),
                OffsetDateTime.now().plusDays(refreshDays));

        return Map.of(
                "accessToken", jwtService.create(userId, mobileNumber, role, retailerId),
                "refreshToken", nextRefreshToken,
                "tokenType", "Bearer");
    }

    @PostMapping("/logout")
    @Transactional
    public Map<String, String> logout(@Valid @RequestBody Refresh request) {
        database.execute(
                """
                        UPDATE refresh_tokens
                        SET revoked_at = CURRENT_TIMESTAMP
                        WHERE token_hash = ? AND revoked_at IS NULL
                        """,
                hash(request.refreshToken()));
        return Map.of("message", "Logged out");
    }

    private static String generateRefreshToken() {
        byte[] bytes = new byte[48];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static Number number(Object value) {
        return (Number) value;
    }

    private static Long nullableLong(Object value) {
        return value == null ? null : number(value).longValue();
    }
}
