package in.vyaparsetu.backend.orders;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import in.vyaparsetu.backend.security.AuthPrincipal;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
public class OrderController {

    private static final Map<String, List<String>> STATUS_TRANSITIONS = Map.of(
            "PLACED", List.of("CONFIRMED", "REJECTED", "CANCELLED"),
            "CONFIRMED", List.of("PROCESSING", "CANCELLED"),
            "PROCESSING", List.of("READY_FOR_DISPATCH", "CANCELLED"),
            "READY_FOR_DISPATCH", List.of("DISPATCHED", "CANCELLED"),
            "DISPATCHED", List.of("DELIVERED"),
            "DELIVERED", List.of(),
            "CANCELLED", List.of(),
            "REJECTED", List.of());

    private final JpaQueryExecutor database;

    public OrderController(JpaQueryExecutor database) {
        this.database = database;
    }

    public record Item(
            @NotNull Long productId,
            @NotNull @DecimalMin("0.001") BigDecimal quantity) {
    }

    public record NewOrder(
            Long deliveryAddressId,
            String customerNote,
            @NotEmpty List<@Valid Item> items) {
    }

    public record Status(@NotBlank String status, String remarks) {
    }

    public record Payment(@NotNull @DecimalMin("0.01") BigDecimal amount) {
    }

    @PostMapping("/retailer/orders")
    @PreAuthorize("hasRole('RETAILER')")
    @Transactional
    public Map<String, Object> place(
            @AuthenticationPrincipal AuthPrincipal user,
            @Valid @RequestBody NewOrder request) {
        if (user.retailerId() == null) {
            throw new IllegalArgumentException("Retailer account is not linked");
        }

        if (request.deliveryAddressId() != null) {
            Number addressCount = (Number) database.value(
                    """
                            SELECT COUNT(*)
                            FROM retailer_addresses
                            WHERE id = ? AND retailer_id = ? AND is_active
                            """,
                    request.deliveryAddressId(),
                    user.retailerId());
            if (addressCount.longValue() == 0) {
                throw new IllegalArgumentException("Invalid delivery address");
            }
        }

        String orderNumber = "VS-" + UUID.randomUUID().toString()
                .substring(0, 8)
                .toUpperCase();
        long orderId = database.insertAndGetId(
                """
                        INSERT INTO orders(
                            order_number, retailer_id, delivery_address_id, customer_note
                        )
                        VALUES (?, ?, ?, ?)
                        """,
                orderNumber,
                user.retailerId(),
                request.deliveryAddressId(),
                request.customerNote());

        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;

        for (Item item : request.items()) {
            List<Object[]> rows = database.query(
                    """
                            SELECT p.id, p.product_name, p.sku, p.selling_price, p.tax_rate,
                                   p.min_order_quantity, p.quantity_step, u.name
                            FROM products p
                            JOIN units u ON u.id = p.unit_id
                            WHERE p.id = ? AND p.is_active AND p.deleted_at IS NULL
                            """,
                    item.productId());

            if (rows.isEmpty()) {
                throw new IllegalArgumentException("Product unavailable: " + item.productId());
            }

            Object[] product = rows.get(0);
            BigDecimal price = (BigDecimal) product[3];
            BigDecimal taxRate = (BigDecimal) product[4];
            BigDecimal minimumQuantity = (BigDecimal) product[5];
            BigDecimal quantityStep = (BigDecimal) product[6];
            if (item.quantity().compareTo(minimumQuantity) < 0
                    || item.quantity().remainder(quantityStep).compareTo(BigDecimal.ZERO) != 0) {
                throw new IllegalArgumentException("Invalid quantity for " + product[1]);
            }

            BigDecimal lineSubtotal = price.multiply(item.quantity())
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTax = lineSubtotal.multiply(taxRate)
                    .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
            BigDecimal lineTotal = lineSubtotal.add(lineTax);

            database.execute(
                    """
                            INSERT INTO order_items(
                                order_id, product_id, product_name, sku_snapshot,
                                unit_name_snapshot, quantity, unit_price, tax_rate,
                                line_subtotal, line_tax_amount, line_total
                            )
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    orderId,
                    product[0],
                    product[1],
                    product[2],
                    product[7],
                    item.quantity(),
                    price,
                    taxRate,
                    lineSubtotal,
                    lineTax,
                    lineTotal);

            subtotal = subtotal.add(lineSubtotal);
            tax = tax.add(lineTax);
            total = total.add(lineTotal);
        }

        database.execute(
                "UPDATE orders SET subtotal = ?, tax_amount = ?, grand_total = ? WHERE id = ?",
                subtotal,
                tax,
                total,
                orderId);
        database.execute(
                """
                        INSERT INTO order_status_history(order_id, new_status, changed_by, remarks)
                        VALUES (?, 'PLACED', ?, 'Retailer placed order')
                        """,
                orderId,
                user.userId());
        database.execute(
                """
                        INSERT INTO notification_outbox(
                            event_type, aggregate_type, aggregate_id, payload
                        )
                        VALUES ('NEW_ORDER', 'ORDER', ?, CAST(? AS JSONB))
                        """,
                orderId,
                "{\"orderId\":" + orderId
                        + ",\"orderNumber\":\"" + orderNumber + "\"}");

        return Map.of(
                "orderId", orderId,
                "orderNumber", orderNumber,
                "orderStatus", "PLACED",
                "paymentMethod", "COD",
                "paymentStatus", "UNPAID",
                "grandTotal", total);
    }

    @GetMapping("/retailer/orders")
    @PreAuthorize("hasRole('RETAILER')")
    public List<Map<String, Object>> retailerOrders(@AuthenticationPrincipal AuthPrincipal user) {
        List<Object[]> rows = database.query(
                """
                        SELECT id, order_number, order_status, payment_status,
                               grand_total, placed_at
                        FROM orders
                        WHERE retailer_id = ?
                        ORDER BY placed_at DESC
                        """,
                user.retailerId());

        List<Map<String, Object>> orders = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            orders.add(Map.of(
                    "id", ((Number) row[0]).longValue(),
                    "orderNumber", row[1],
                    "orderStatus", row[2],
                    "paymentStatus", row[3],
                    "grandTotal", row[4],
                    "placedAt", toInstant(row[5])));
        }
        return orders;
    }

    @GetMapping("/admin/orders")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Map<String, Object>> all() {
        List<Object[]> rows = database.query(
                """
                        SELECT o.id, o.order_number, o.order_status, o.payment_status,
                               o.grand_total, o.placed_at, r.business_name, r.mobile_number
                        FROM orders o
                        JOIN retailers r ON r.id = o.retailer_id
                        ORDER BY o.placed_at DESC
                        """);

        List<Map<String, Object>> orders = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            orders.add(Map.of(
                    "id", ((Number) row[0]).longValue(),
                    "orderNumber", row[1],
                    "orderStatus", row[2],
                    "paymentStatus", row[3],
                    "grandTotal", row[4],
                    "retailerName", row[6],
                    "retailerMobile", row[7],
                    "placedAt", toInstant(row[5])));
        }
        return orders;
    }

    @PatchMapping("/admin/orders/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, String> status(
            @PathVariable long id,
            @AuthenticationPrincipal AuthPrincipal user,
            @Valid @RequestBody Status request) {
        if (!List.of(
                "CONFIRMED",
                "PROCESSING",
                "READY_FOR_DISPATCH",
                "DISPATCHED",
                "DELIVERED",
                "CANCELLED",
                "REJECTED").contains(request.status())) {
            throw new IllegalArgumentException("Unsupported status");
        }

        List<Object[]> rows = database.query("SELECT order_status FROM orders WHERE id = ?", id);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Order not found");
        }

        String oldStatus = (String) rows.get(0)[0];
        if (!STATUS_TRANSITIONS.getOrDefault(oldStatus, List.of()).contains(request.status())) {
            throw new IllegalArgumentException("Invalid status transition");
        }

        database.execute(
                """
                        UPDATE orders
                        SET order_status = ?,
                            confirmed_at = CASE WHEN ? = 'CONFIRMED' THEN now() ELSE confirmed_at END,
                            dispatched_at = CASE WHEN ? = 'DISPATCHED' THEN now() ELSE dispatched_at END,
                            delivered_at = CASE WHEN ? = 'DELIVERED' THEN now() ELSE delivered_at END,
                            cancelled_at = CASE
                                WHEN ? IN ('CANCELLED', 'REJECTED') THEN now()
                                ELSE cancelled_at
                            END
                        WHERE id = ?
                        """,
                request.status(),
                request.status(),
                request.status(),
                request.status(),
                request.status(),
                id);
        database.execute(
                """
                        INSERT INTO order_status_history(
                            order_id, old_status, new_status, changed_by, remarks
                        )
                        VALUES (?, ?, ?, ?, ?)
                        """,
                id,
                oldStatus,
                request.status(),
                user.userId(),
                request.remarks());

        return Map.of("oldStatus", oldStatus, "newStatus", request.status());
    }

    @PostMapping("/admin/orders/{id}/payments")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Map<String, Object> payment(
            @PathVariable long id,
            @AuthenticationPrincipal AuthPrincipal user,
            @Valid @RequestBody Payment payment) {
        List<Object[]> rows = database.query(
                "SELECT grand_total, paid_amount FROM orders WHERE id = ? FOR UPDATE",
                id);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Order not found");
        }

        BigDecimal grandTotal = (BigDecimal) rows.get(0)[0];
        BigDecimal paidAmount = ((BigDecimal) rows.get(0)[1]).add(payment.amount());
        if (paidAmount.compareTo(grandTotal) > 0) {
            throw new IllegalArgumentException("Payment exceeds balance");
        }

        String paymentStatus = paidAmount.compareTo(grandTotal) == 0
                ? "PAID"
                : "PARTIALLY_PAID";
        database.execute(
                """
                        UPDATE orders
                        SET paid_amount = ?, payment_status = ?, payment_collected_at = now(),
                            payment_collected_by = ?
                        WHERE id = ?
                        """,
                paidAmount,
                paymentStatus,
                user.userId(),
                id);

        return Map.of(
                "paidAmount", paidAmount,
                "paymentStatus", paymentStatus,
                "balance", grandTotal.subtract(paidAmount));
    }

    private static Instant toInstant(Object value) {
        if (value instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime.toInstant();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        throw new IllegalStateException(
                "Unexpected timestamp type from database: " + value.getClass().getName());
    }
}
