package in.vyaparsetu.backend.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.util.Base64;
import java.util.Date;
import java.util.Map;

@Service
public class JwtService {

    private final SecretKey key;
    private final long timeToLiveMillis;

    public JwtService(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.access-token-minutes:30}") long accessTokenMinutes) {
        try {
            byte[] keyBytes = Base64.getDecoder().decode(secret);
            if (keyBytes.length < 32) {
                throw new IllegalArgumentException("JWT key is too short");
            }
            key = Keys.hmacShaKeyFor(keyBytes);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "JWT_SECRET must be Base64 encoding of at least 32 random bytes",
                    exception);
        }
        timeToLiveMillis = accessTokenMinutes * 60_000L;
    }

    public String create(long userId, String mobile, String role, Long retailerId) {
        Date issuedAt = new Date();
        var claims = Jwts.builder()
                .claims(Map.of("mobile", mobile, "role", role))
                .subject(Long.toString(userId))
                .issuedAt(issuedAt)
                .expiration(new Date(issuedAt.getTime() + timeToLiveMillis));
        if (retailerId != null) {
            claims.claim("retailerId", retailerId);
        }
        return claims.signWith(key).compact();
    }

    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
