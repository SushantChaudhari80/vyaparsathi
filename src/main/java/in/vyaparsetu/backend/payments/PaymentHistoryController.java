package in.vyaparsetu.backend.payments;

import in.vyaparsetu.backend.security.AuthPrincipal;
import in.vyaparsetu.backend.security.TenantAccess;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
public class PaymentHistoryController {

    private final PaymentHistoryService paymentHistory;
    private final TenantAccess tenantAccess;

    public PaymentHistoryController(
            PaymentHistoryService paymentHistory,
            TenantAccess tenantAccess) {
        this.paymentHistory = paymentHistory;
        this.tenantAccess = tenantAccess;
    }

    public record PaymentRequest(
            @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @Pattern(regexp = "(?i)CASH|UPI|BANK_TRANSFER|CHEQUE|OTHER") String paymentMethod,
            @PastOrPresent LocalDate paymentDate,
            @Size(max = 120) String referenceNumber,
            @Size(max = 500) String notes) {
    }

    @GetMapping("/admin/payments/dues")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Map<String, Object>> allRetailerDues(
            @AuthenticationPrincipal AuthPrincipal admin) {
        return paymentHistory.allDues(tenantAccess.requireAdminId(admin));
    }

    @GetMapping("/admin/payments")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Map<String, Object>> adminHistory(
            @AuthenticationPrincipal AuthPrincipal admin,
            @RequestParam(required = false) Long retailerId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        validateDateRange(from, to);
        validatePagination(limit, offset);
        return paymentHistory.history(
                retailerId,
                tenantAccess.requireAdminId(admin),
                from,
                to,
                limit,
                offset);
    }

    @GetMapping("/admin/retailers/{retailerId}/payments")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Map<String, Object>> adminRetailerHistory(
            @AuthenticationPrincipal AuthPrincipal admin,
            @PathVariable long retailerId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        validateDateRange(from, to);
        validatePagination(limit, offset);
        return paymentHistory.history(
                retailerId,
                tenantAccess.requireAdminId(admin),
                from,
                to,
                limit,
                offset);
    }

    @GetMapping("/admin/retailers/{retailerId}/payments/dues")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> adminRetailerDues(
            @AuthenticationPrincipal AuthPrincipal admin,
            @PathVariable long retailerId) {
        return paymentHistory.dues(
                retailerId,
                tenantAccess.requireAdminId(admin));
    }

    @PostMapping("/admin/retailers/{retailerId}/payments")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> collectForRetailer(
            @PathVariable long retailerId,
            @AuthenticationPrincipal AuthPrincipal admin,
            @Valid @RequestBody PaymentRequest request) {
        return paymentHistory.collectForRetailer(
                retailerId,
                admin.userId(),
                tenantAccess.requireAdminId(admin),
                request.amount(),
                request.paymentMethod(),
                request.paymentDate(),
                request.referenceNumber(),
                request.notes());
    }

    @GetMapping("/retailer/payments")
    @PreAuthorize("hasRole('RETAILER')")
    public List<Map<String, Object>> retailerHistory(
            @AuthenticationPrincipal AuthPrincipal retailer,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        validateDateRange(from, to);
        validatePagination(limit, offset);
        return paymentHistory.history(
                requireRetailerId(retailer), from, to, limit, offset);
    }

    @GetMapping("/retailer/payments/dues")
    @PreAuthorize("hasRole('RETAILER')")
    public Map<String, Object> retailerDues(@AuthenticationPrincipal AuthPrincipal retailer) {
        return paymentHistory.dues(requireRetailerId(retailer));
    }

    private static long requireRetailerId(AuthPrincipal principal) {
        if (principal == null || principal.retailerId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Retailer account is not linked");
        }
        return principal.retailerId();
    }

    private static void validateDateRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("'from' date must be on or before 'to' date");
        }
    }

    private static void validatePagination(int limit, int offset) {
        if (limit < 1 || limit > 500 || offset < 0) {
            throw new IllegalArgumentException(
                    "limit must be between 1 and 500 and offset must be non-negative");
        }
    }
}
