package in.vyaparsetu.backend.orders;

import in.vyaparsetu.backend.notifications.NotificationInboxStore;
import in.vyaparsetu.backend.notifications.NotificationOutboxCreatedEvent;
import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import in.vyaparsetu.backend.payments.PaymentHistoryService;
import in.vyaparsetu.backend.security.AuthPrincipal;
import in.vyaparsetu.backend.security.TenantAccess;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
    private final PaymentHistoryService paymentHistory;
    private final NotificationInboxStore notificationInbox;
    private final ApplicationEventPublisher eventPublisher;
    private final TenantAccess tenantAccess;

    public OrderController(
            JpaQueryExecutor database,
            PaymentHistoryService paymentHistory,
            NotificationInboxStore notificationInbox,
            ApplicationEventPublisher eventPublisher,
            TenantAccess tenantAccess) {
        this.database = database;
        this.paymentHistory = paymentHistory;
        this.notificationInbox = notificationInbox;
        this.eventPublisher = eventPublisher;
        this.tenantAccess = tenantAccess;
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

    public record Payment(
            @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            @Pattern(regexp = "(?i)CASH|UPI|BANK_TRANSFER|CHEQUE|OTHER") String paymentMethod,
            @PastOrPresent LocalDate paymentDate,
            @Size(max = 120) String referenceNumber,
            @Size(max = 500) String notes) {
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
        long adminId = tenantAccess.requireAdminId(user);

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
                            order_number, retailer_id, placed_by_user_id,
                            delivery_address_id, customer_note
                        )
                        VALUES (?, ?, ?, ?, ?)
                        """,
                orderNumber,
                user.retailerId(),
                user.userId(),
                request.deliveryAddressId(),
                request.customerNote());

        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;

        for (Item item : request.items()) {
            List<Object[]> rows = database.query(
                    """
                            SELECT p.id, p.product_name, p.selling_price, u.name
                            FROM products p
                            JOIN units u ON u.id = p.unit_id
                            WHERE p.id = ? AND p.owner_admin_id = ?
                            """,
                    item.productId(),
                    adminId);

            if (rows.isEmpty()) {
                throw new IllegalArgumentException("Product unavailable: " + item.productId());
            }

            Object[] product = rows.get(0);
            BigDecimal price = (BigDecimal) product[2];

            BigDecimal lineSubtotal = price.multiply(item.quantity())
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineTax = BigDecimal.ZERO;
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
                    null,
                    product[3],
                    item.quantity(),
                    price,
                    BigDecimal.ZERO,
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
        long outboxId = database.insertAndGetId(
                """
                        INSERT INTO notification_outbox(
                            event_type, aggregate_type, aggregate_id, payload
                        )
                        VALUES (
                            'NEW_ORDER', 'ORDER', ?,
                            jsonb_build_object(
                                'orderId', ?, 'orderNumber', ?, 'retailerId', ?,
                                'retailerName', (
                                    SELECT business_name FROM retailers WHERE id = ?
                                )
                            )
                        )
                        """,
                orderId,
                orderId,
                orderNumber,
                user.retailerId(),
                user.retailerId());
        notificationInbox.addOrderPlaced(
                outboxId,
                orderId,
                orderNumber,
                user.retailerId());
        eventPublisher.publishEvent(new NotificationOutboxCreatedEvent(outboxId));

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
    public List<Map<String, Object>> all(
            @AuthenticationPrincipal AuthPrincipal principal) {
        List<Object[]> rows = database.query(
                """
                        SELECT o.id, o.order_number, o.order_status, o.payment_status,
                               o.grand_total, o.placed_at, r.business_name, r.mobile_number,
                               a.village_city
                        FROM orders o
                        JOIN retailers r ON r.id = o.retailer_id
                        LEFT JOIN retailer_addresses a ON a.id = o.delivery_address_id
                        WHERE r.owner_admin_id = ?
                        ORDER BY o.placed_at DESC
                        """,
                tenantAccess.requireAdminId(principal));

        List<Map<String, Object>> orders = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            Map<String, Object> order = new LinkedHashMap<>();
            order.put("id", ((Number) row[0]).longValue());
            order.put("orderNumber", row[1]);
            order.put("orderStatus", row[2]);
            order.put("paymentStatus", row[3]);
            order.put("grandTotal", row[4]);
            order.put("retailerName", row[6]);
            order.put("retailerMobile", row[7]);
            order.put("placedAt", toInstant(row[5]));
            order.put("city", row[8]);
            orders.add(order);
        }
        return orders;
    }

    @GetMapping("/admin/orders/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> details(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable long id) {
        List<Object[]> rows = database.query(
                """
                        SELECT o.id, o.order_number, o.retailer_id, o.delivery_address_id,
                               o.order_status, o.payment_method, o.payment_status,
                               o.subtotal, o.discount_amount, o.tax_amount, o.delivery_charge,
                               o.grand_total, o.paid_amount, o.customer_note, o.distributor_note,
                               o.placed_at, o.confirmed_at, o.dispatched_at, o.delivered_at,
                               o.cancelled_at, o.payment_collected_at, o.payment_collected_by,
                               o.created_at, o.updated_at,
                               r.retailer_code, r.business_name, r.contact_name, r.mobile_number,
                               r.alternate_mobile, r.email, r.gstin, r.address_line1,
                               r.address_line2, r.village_city, r.taluka, r.district,
                               r.state, r.pincode, r.notes, r.is_active, r.deleted_at,
                               r.created_at, r.updated_at,
                               collector.full_name, collector.mobile_number
                        FROM orders o
                        JOIN retailers r ON r.id = o.retailer_id
                        LEFT JOIN users collector ON collector.id = o.payment_collected_by
                        WHERE o.id = ? AND r.owner_admin_id = ?
                        """,
                id,
                tenantAccess.requireAdminId(principal));
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        }

        Object[] row = rows.get(0);
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", row[0]);
        order.put("orderNumber", row[1]);
        order.put("retailerId", row[2]);
        order.put("deliveryAddressId", row[3]);
        order.put("orderStatus", row[4]);
        order.put("paymentMethod", row[5]);
        order.put("paymentStatus", row[6]);
        order.put("subtotal", row[7]);
        order.put("discountAmount", row[8]);
        order.put("taxAmount", row[9]);
        order.put("deliveryCharge", row[10]);
        order.put("grandTotal", row[11]);
        order.put("paidAmount", row[12]);
        order.put("customerNote", row[13]);
        order.put("distributorNote", row[14]);
        order.put("placedAt", row[15]);
        order.put("confirmedAt", row[16]);
        order.put("dispatchedAt", row[17]);
        order.put("deliveredAt", row[18]);
        order.put("cancelledAt", row[19]);
        order.put("paymentCollectedAt", row[20]);
        order.put("paymentCollectedBy", row[21]);
        order.put("createdAt", row[22]);
        order.put("updatedAt", row[23]);

        Map<String, Object> retailer = new LinkedHashMap<>();
        retailer.put("id", row[2]);
        retailer.put("retailerCode", row[24]);
        retailer.put("businessName", row[25]);
        retailer.put("contactName", row[26]);
        retailer.put("mobileNumber", row[27]);
        retailer.put("alternateMobile", row[28]);
        retailer.put("email", row[29]);
        retailer.put("gstin", row[30]);
        retailer.put("addressLine1", row[31]);
        retailer.put("addressLine2", row[32]);
        retailer.put("villageCity", row[33]);
        retailer.put("taluka", row[34]);
        retailer.put("district", row[35]);
        retailer.put("state", row[36]);
        retailer.put("pincode", row[37]);
        retailer.put("notes", row[38]);
        retailer.put("isActive", row[39]);
        retailer.put("deletedAt", row[40]);
        retailer.put("createdAt", row[41]);
        retailer.put("updatedAt", row[42]);
        order.put("retailer", retailer);

        Map<String, Object> paymentCollector = null;
        if (row[21] != null) {
            paymentCollector = new LinkedHashMap<>();
            paymentCollector.put("id", row[21]);
            paymentCollector.put("fullName", row[43]);
            paymentCollector.put("mobileNumber", row[44]);
        }
        order.put("paymentCollector", paymentCollector);

        if (row[3] == null) {
            order.put("deliveryAddress", null);
        } else {
            List<Object[]> addressRows = database.query(
                    """
                            SELECT id, retailer_id, address_label, contact_name, mobile_number,
                                   address_line1, address_line2, village_city, taluka, district,
                                   state, pincode, is_default, is_active, created_at, updated_at
                            FROM retailer_addresses
                            WHERE id = ?
                            """,
                    row[3]);
            if (!addressRows.isEmpty()) {
                Object[] addressRow = addressRows.get(0);
                Map<String, Object> address = new LinkedHashMap<>();
                address.put("id", addressRow[0]);
                address.put("retailerId", addressRow[1]);
                address.put("addressLabel", addressRow[2]);
                address.put("contactName", addressRow[3]);
                address.put("mobileNumber", addressRow[4]);
                address.put("addressLine1", addressRow[5]);
                address.put("addressLine2", addressRow[6]);
                address.put("villageCity", addressRow[7]);
                address.put("taluka", addressRow[8]);
                address.put("district", addressRow[9]);
                address.put("state", addressRow[10]);
                address.put("pincode", addressRow[11]);
                address.put("isDefault", addressRow[12]);
                address.put("isActive", addressRow[13]);
                address.put("createdAt", addressRow[14]);
                address.put("updatedAt", addressRow[15]);
                order.put("deliveryAddress", address);
            } else {
                order.put("deliveryAddress", null);
            }
        }

        List<Object[]> itemRows = database.query(
                """
                        SELECT id, order_id, product_id, product_name, sku_snapshot,
                               unit_name_snapshot, quantity, unit_price, tax_rate,
                               discount_amount, line_subtotal, line_tax_amount, line_total,
                               created_at
                        FROM order_items
                        WHERE order_id = ?
                        ORDER BY id
                        """,
                id);
        List<Map<String, Object>> items = new ArrayList<>(itemRows.size());
        for (Object[] itemRow : itemRows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", itemRow[0]);
            item.put("orderId", itemRow[1]);
            item.put("productId", itemRow[2]);
            item.put("productName", itemRow[3]);
            item.put("skuSnapshot", itemRow[4]);
            item.put("unitName", itemRow[5]);
            item.put("quantity", itemRow[6]);
            item.put("unitPrice", itemRow[7]);
            item.put("taxRate", itemRow[8]);
            item.put("discountAmount", itemRow[9]);
            item.put("lineSubtotal", itemRow[10]);
            item.put("lineTaxAmount", itemRow[11]);
            item.put("lineTotal", itemRow[12]);
            item.put("createdAt", itemRow[13]);
            items.add(item);
        }
        order.put("items", items);

        List<Object[]> historyRows = database.query(
                """
                        SELECT h.id, h.old_status, h.new_status, h.changed_by,
                               u.full_name, u.mobile_number, h.remarks, h.created_at
                        FROM order_status_history h
                        LEFT JOIN users u ON u.id = h.changed_by
                        WHERE h.order_id = ?
                        ORDER BY h.created_at, h.id
                        """,
                id);
        List<Map<String, Object>> statusHistory = new ArrayList<>(historyRows.size());
        for (Object[] historyRow : historyRows) {
            Map<String, Object> history = new LinkedHashMap<>();
            history.put("id", historyRow[0]);
            history.put("oldStatus", historyRow[1]);
            history.put("newStatus", historyRow[2]);
            history.put("changedBy", historyRow[3]);
            history.put("changedByName", historyRow[4]);
            history.put("changedByMobile", historyRow[5]);
            history.put("remarks", historyRow[6]);
            history.put("createdAt", historyRow[7]);
            statusHistory.add(history);
        }
        order.put("statusHistory", statusHistory);

        return order;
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

        List<Object[]> rows = database.query(
                """
                        SELECT o.order_status, o.order_number,
                               COALESCE(
                                   o.placed_by_user_id,
                                   (
                                       SELECT u.id
                                       FROM users u
                                       WHERE u.retailer_id = o.retailer_id AND u.is_active
                                       ORDER BY u.id
                                       LIMIT 1
                                   )
                               )
                        FROM orders o
                        JOIN retailers retailer ON retailer.id = o.retailer_id
                        WHERE o.id = ? AND retailer.owner_admin_id = ?
                        """,
                id,
                tenantAccess.requireAdminId(user));
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Order not found");
        }

        String oldStatus = (String) rows.get(0)[0];
        String orderNumber = (String) rows.get(0)[1];
        Long retailerUserId = rows.get(0)[2] == null
                ? null
                : ((Number) rows.get(0)[2]).longValue();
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
        long outboxId = database.insertAndGetId(
                """
                        INSERT INTO notification_outbox(
                            event_type, aggregate_type, aggregate_id,
                            recipient_user_id, payload
                        )
                        VALUES (
                            'ORDER_STATUS_UPDATED', 'ORDER', ?, ?,
                            jsonb_build_object(
                                'orderId', ?, 'orderNumber', ?, 'status', ?
                            )
                        )
                        """,
                id,
                retailerUserId,
                id,
                orderNumber,
                request.status());
        notificationInbox.addOrderStatus(
                outboxId,
                retailerUserId,
                id,
                orderNumber,
                request.status());
        eventPublisher.publishEvent(new NotificationOutboxCreatedEvent(outboxId));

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
                """
                        SELECT o.grand_total, o.paid_amount, o.order_number,
                               COALESCE(
                                   o.placed_by_user_id,
                                   (
                                       SELECT u.id
                                       FROM users u
                                       WHERE u.retailer_id = o.retailer_id AND u.is_active
                                       ORDER BY u.id
                                       LIMIT 1
                                   )
                               ),
                               o.retailer_id
                        FROM orders o
                        JOIN retailers retailer ON retailer.id = o.retailer_id
                        WHERE o.id = ? AND retailer.owner_admin_id = ?
                        FOR UPDATE
                        """,
                id,
                tenantAccess.requireAdminId(user));
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Order not found");
        }

        BigDecimal grandTotal = (BigDecimal) rows.get(0)[0];
        BigDecimal paidAmount = ((BigDecimal) rows.get(0)[1]).add(payment.amount());
        String orderNumber = (String) rows.get(0)[2];
        Long retailerUserId = rows.get(0)[3] == null
                ? null
                : ((Number) rows.get(0)[3]).longValue();
        long retailerId = ((Number) rows.get(0)[4]).longValue();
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
        paymentHistory.recordOrderPayment(
                retailerId,
                id,
                user.userId(),
                payment.amount(),
                payment.paymentMethod(),
                payment.paymentDate(),
                payment.referenceNumber(),
                payment.notes());
        long outboxId = database.insertAndGetId(
                """
                        INSERT INTO notification_outbox(
                            event_type, aggregate_type, aggregate_id,
                            recipient_user_id, payload
                        )
                        VALUES (
                            'ORDER_PAYMENT_ADDED', 'ORDER', ?, ?,
                            jsonb_build_object(
                                'orderId', ?, 'orderNumber', ?, 'amount', ?
                            )
                        )
                        """,
                id,
                retailerUserId,
                id,
                orderNumber,
                payment.amount().toPlainString());
        notificationInbox.addPaymentCollected(
                outboxId,
                retailerUserId,
                id,
                orderNumber,
                payment.amount().toPlainString());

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
