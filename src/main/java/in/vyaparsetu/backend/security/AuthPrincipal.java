package in.vyaparsetu.backend.security;

public record AuthPrincipal(
        long userId,
        String mobile,
        String role,
        Long retailerId) {
}
