package in.vyaparsetu.backend.payments;

import in.vyaparsetu.backend.notifications.NotificationInboxStore;
import in.vyaparsetu.backend.notifications.NotificationOutboxCreatedEvent;
import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class PaymentHistoryService {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private final JpaQueryExecutor database;
    private final NotificationInboxStore notificationInbox;
    private final ApplicationEventPublisher eventPublisher;

    public PaymentHistoryService(
            JpaQueryExecutor database,
            NotificationInboxStore notificationInbox,
            ApplicationEventPublisher eventPublisher) {
        this.database = database;
        this.notificationInbox = notificationInbox;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public Map<String, Object> collectForRetailer(
            long retailerId,
            long adminUserId,
            BigDecimal amount,
            String paymentMethod,
            LocalDate paymentDate,
            String referenceNumber,
            String notes) {
        return collectForRetailer(
                retailerId,
                adminUserId,
                null,
                amount,
                paymentMethod,
                paymentDate,
                referenceNumber,
                notes);
    }

    @Transactional
    public Map<String, Object> collectForRetailer(
            long retailerId,
            long adminUserId,
            Long ownerAdminId,
            BigDecimal amount,
            String paymentMethod,
            LocalDate paymentDate,
            String referenceNumber,
            String notes) {
        String retailerSql = """
                        SELECT retailer.id,
                               (
                                   SELECT retailer_user.id
                                   FROM users retailer_user
                                   JOIN roles retailer_role
                                     ON retailer_role.id = retailer_user.role_id
                                    AND retailer_role.code = 'RETAILER'
                                   WHERE retailer_user.retailer_id = retailer.id
                                     AND retailer_user.is_active
                                   ORDER BY retailer_user.id
                                   LIMIT 1
                               )
                        FROM retailers retailer
                        WHERE retailer.id = ? AND retailer.deleted_at IS NULL
                        """;
        List<Object> retailerParameters = new ArrayList<>();
        retailerParameters.add(retailerId);
        if (ownerAdminId != null) {
            retailerSql += " AND retailer.owner_admin_id = ?";
            retailerParameters.add(ownerAdminId);
        }
        retailerSql += " FOR UPDATE";
        List<Object[]> retailerRows = database.query(
                retailerSql,
                retailerParameters.toArray());
        if (retailerRows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Retailer not found");
        }
        Long retailerUserId = retailerRows.get(0)[1] == null
                ? null
                : ((Number) retailerRows.get(0)[1]).longValue();

        List<Object[]> orders = database.query(
                """
                        SELECT id, order_number, grand_total, paid_amount
                        FROM orders
                        WHERE retailer_id = ? AND paid_amount < grand_total
                        ORDER BY placed_at, id
                        FOR UPDATE
                        """,
                retailerId);

        BigDecimal due = BigDecimal.ZERO;
        for (Object[] order : orders) {
            due = due.add(((BigDecimal) order[2]).subtract((BigDecimal) order[3]));
        }
        if (amount.compareTo(due) > 0) {
            throw new IllegalArgumentException("Payment exceeds retailer's outstanding dues");
        }

        LocalDate effectiveDate = paymentDate == null
                ? LocalDate.now(BUSINESS_ZONE)
                : paymentDate;
        String method = normalizeMethod(paymentMethod);
        long transactionId = insertTransaction(
                retailerId,
                null,
                amount,
                method,
                effectiveDate,
                referenceNumber,
                notes,
                adminUserId);

        if (retailerUserId != null) {
            long outboxId = database.insertAndGetId(
                    """
                            INSERT INTO notification_outbox(
                                event_type, aggregate_type, aggregate_id,
                                recipient_user_id, payload
                            )
                            VALUES (
                                'RETAILER_PAYMENT_COLLECTED', 'PAYMENT', ?, ?,
                                jsonb_build_object(
                                    'paymentId', ?, 'retailerId', ?, 'amount', ?
                                )
                            )
                            """,
                    transactionId,
                    retailerUserId,
                    transactionId,
                    retailerId,
                    amount.toPlainString());
            notificationInbox.addRetailerPaymentCollected(
                    outboxId,
                    retailerUserId,
                    transactionId,
                    retailerId,
                    amount.toPlainString());
            eventPublisher.publishEvent(new NotificationOutboxCreatedEvent(outboxId));
        }

        BigDecimal remaining = amount;
        List<Map<String, Object>> allocations = new ArrayList<>();
        for (Object[] order : orders) {
            if (remaining.signum() == 0) {
                break;
            }

            long orderId = ((Number) order[0]).longValue();
            BigDecimal balance = ((BigDecimal) order[2]).subtract((BigDecimal) order[3]);
            BigDecimal allocated = remaining.min(balance);
            BigDecimal paidAmount = ((BigDecimal) order[3]).add(allocated);
            String paymentStatus = paidAmount.compareTo((BigDecimal) order[2]) == 0
                    ? "PAID"
                    : "PARTIALLY_PAID";

            database.execute(
                    """
                            UPDATE orders
                            SET paid_amount = ?, payment_status = ?,
                                payment_collected_at = CURRENT_TIMESTAMP,
                                payment_collected_by = ?
                            WHERE id = ?
                            """,
                    paidAmount,
                    paymentStatus,
                    adminUserId,
                    orderId);
            addAllocation(transactionId, orderId, allocated);

            Map<String, Object> allocation = new LinkedHashMap<>();
            allocation.put("orderId", orderId);
            allocation.put("orderNumber", order[1]);
            allocation.put("amount", allocated);
            allocations.add(allocation);
            remaining = remaining.subtract(allocated);
        }

        if (remaining.signum() != 0) {
            throw new IllegalStateException("Payment allocation did not match the collected amount");
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("paymentId", transactionId);
        response.put("retailerId", retailerId);
        response.put("amount", amount);
        response.put("paymentMethod", method);
        response.put("paymentDate", effectiveDate);
        response.put("allocations", allocations);
        response.put("remainingDue", due.subtract(amount));
        return response;
    }

    @Transactional
    public void recordOrderPayment(
            long retailerId,
            long orderId,
            long adminUserId,
            BigDecimal amount,
            String paymentMethod,
            LocalDate paymentDate,
            String referenceNumber,
            String notes) {
        long transactionId = insertTransaction(
                retailerId,
                orderId,
                amount,
                normalizeMethod(paymentMethod),
                paymentDate == null ? LocalDate.now(BUSINESS_ZONE) : paymentDate,
                referenceNumber,
                notes,
                adminUserId);
        addAllocation(transactionId, orderId, amount);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(
            Long retailerId,
            LocalDate from,
            LocalDate to,
            int limit,
            int offset) {
        return history(retailerId, null, from, to, limit, offset);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(
            Long retailerId,
            Long ownerAdminId,
            LocalDate from,
            LocalDate to,
            int limit,
            int offset) {
        StringBuilder sql = new StringBuilder(
                """
                        SELECT h.entry_type, h.entry_id, h.payment_id, h.order_id,
                               h.retailer_id, h.retailer_name, h.amount,
                               h.payment_method, h.entry_date, h.reference_number, h.notes,
                               h.collected_by, h.collected_by_name, h.created_at,
                               h.order_numbers
                        FROM (
                            SELECT 'PURCHASED' AS entry_type,
                                   'PURCHASED-' || o.id::text AS entry_id,
                                   NULL::bigint AS payment_id,
                                   o.id AS order_id,
                                   o.retailer_id,
                                   r.business_name AS retailer_name,
                                   o.grand_total AS amount,
                                   NULL::varchar AS payment_method,
                                   (o.placed_at AT TIME ZONE 'Asia/Kolkata')::date AS entry_date,
                                   NULL::varchar AS reference_number,
                                   'Order placed'::varchar AS notes,
                                   NULL::bigint AS collected_by,
                                   NULL::varchar AS collected_by_name,
                                   o.placed_at AS created_at,
                                   o.order_number AS order_numbers
                            FROM orders o
                            JOIN retailers r ON r.id = o.retailer_id
                            WHERE o.grand_total > 0

                            UNION ALL

                            SELECT 'PAID' AS entry_type,
                                   'PAID-' || p.id::text AS entry_id,
                                   p.id AS payment_id,
                                   NULL::bigint AS order_id,
                                   p.retailer_id,
                                   r.business_name AS retailer_name,
                                   p.amount,
                                   p.payment_method,
                                   p.payment_date AS entry_date,
                                   p.reference_number,
                                   p.notes,
                                   p.collected_by,
                                   u.full_name AS collected_by_name,
                                   p.created_at,
                                   COALESCE(
                                       string_agg(
                                           DISTINCT o.order_number,
                                           ', ' ORDER BY o.order_number),
                                       ''
                                   ) AS order_numbers
                            FROM payment_transactions p
                            JOIN retailers r ON r.id = p.retailer_id
                            LEFT JOIN users u ON u.id = p.collected_by
                            LEFT JOIN payment_allocations a
                                ON a.payment_transaction_id = p.id
                            LEFT JOIN orders o ON o.id = a.order_id
                            GROUP BY p.id, p.retailer_id, r.business_name, p.amount,
                                     p.payment_method, p.payment_date, p.reference_number,
                                     p.notes, p.collected_by, u.full_name, p.created_at
                        ) h
                        WHERE 1 = 1
                        """);
        List<Object> parameters = new ArrayList<>();
        if (retailerId != null) {
            sql.append(" AND h.retailer_id = ?");
            parameters.add(retailerId);
        }
        if (ownerAdminId != null) {
            sql.append("""
                     AND EXISTS (
                         SELECT 1 FROM retailers tenant_retailer
                         WHERE tenant_retailer.id = h.retailer_id
                           AND tenant_retailer.owner_admin_id = ?
                     )
                    """);
            parameters.add(ownerAdminId);
        }
        if (from != null) {
            sql.append(" AND h.entry_date >= ?");
            parameters.add(Date.valueOf(from));
        }
        if (to != null) {
            sql.append(" AND h.entry_date <= ?");
            parameters.add(Date.valueOf(to));
        }
        sql.append("""
                 ORDER BY h.entry_date DESC, h.created_at DESC, h.entry_id DESC
                 LIMIT ? OFFSET ?
                """);
        parameters.add(limit);
        parameters.add(offset);

        List<Object[]> rows = database.query(sql.toString(), parameters.toArray());
        List<Map<String, Object>> history = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("entryType", row[0]);
            entry.put("entryId", row[1]);
            entry.put("paymentId", row[2]);
            entry.put("orderId", row[3]);
            entry.put("retailerId", ((Number) row[4]).longValue());
            entry.put("retailerName", row[5]);
            entry.put("amount", row[6]);
            entry.put("paymentMethod", row[7]);
            entry.put("paymentDate", toLocalDate(row[8]));
            entry.put("referenceNumber", row[9]);
            entry.put("notes", row[10]);
            entry.put("collectedBy", row[11]);
            entry.put("collectedByName", row[12]);
            entry.put("createdAt", toInstant(row[13]));
            entry.put("orderNumbers", row[14]);
            history.add(entry);
        }
        return history;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> dues(long retailerId) {
        return dues(retailerId, null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> dues(long retailerId, Long ownerAdminId) {
        String sql = """
                SELECT r.id, r.business_name,
                       COALESCE(SUM(o.grand_total), 0),
                       COALESCE(SUM(o.paid_amount), 0)
                FROM retailers r
                LEFT JOIN orders o ON o.retailer_id = r.id
                WHERE r.id = ? AND r.deleted_at IS NULL
                """;
        List<Object> parameters = new ArrayList<>();
        parameters.add(retailerId);
        if (ownerAdminId != null) {
            sql += " AND r.owner_admin_id = ?";
            parameters.add(ownerAdminId);
        }
        sql += " GROUP BY r.id, r.business_name";
        List<Object[]> rows = database.query(sql, parameters.toArray());
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Retailer not found");
        }

        return duesResponse(rows.get(0));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> allDues() {
        return allDues(null);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> allDues(Long ownerAdminId) {
        String sql = """
                SELECT r.id, r.business_name,
                       COALESCE(SUM(o.grand_total), 0),
                       COALESCE(SUM(o.paid_amount), 0)
                FROM retailers r
                LEFT JOIN orders o ON o.retailer_id = r.id
                WHERE r.deleted_at IS NULL
                """;
        if (ownerAdminId != null) {
            sql += " AND r.owner_admin_id = ?";
        }
        sql += " GROUP BY r.id, r.business_name ORDER BY r.business_name, r.id";
        List<Object[]> rows = ownerAdminId == null
                ? database.query(sql)
                : database.query(sql, ownerAdminId);
        return rows.stream().map(PaymentHistoryService::duesResponse).toList();
    }

    private static Map<String, Object> duesResponse(Object[] row) {
        BigDecimal totalBilled = (BigDecimal) row[2];
        BigDecimal totalPaid = (BigDecimal) row[3];
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("retailerId", ((Number) row[0]).longValue());
        result.put("retailerName", row[1]);
        result.put("totalBilled", totalBilled);
        result.put("totalPaid", totalPaid);
        result.put("outstandingDue", totalBilled.subtract(totalPaid));
        return result;
    }

    private long insertTransaction(
            long retailerId,
            Long sourceOrderId,
            BigDecimal amount,
            String paymentMethod,
            LocalDate paymentDate,
            String referenceNumber,
            String notes,
            long adminUserId) {
        return database.insertAndGetId(
                """
                        INSERT INTO payment_transactions(
                            retailer_id, source_order_id, amount, payment_method,
                            payment_date, reference_number, notes, collected_by
                        )
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                retailerId,
                sourceOrderId,
                amount,
                paymentMethod,
                Date.valueOf(paymentDate),
                referenceNumber,
                notes,
                adminUserId);
    }

    private void addAllocation(long transactionId, long orderId, BigDecimal amount) {
        database.execute(
                """
                        INSERT INTO payment_allocations(
                            payment_transaction_id, order_id, amount
                        )
                        VALUES (?, ?, ?)
                        """,
                transactionId,
                orderId,
                amount);
    }

    private static String normalizeMethod(String paymentMethod) {
        return paymentMethod == null
                ? "CASH"
                : paymentMethod.toUpperCase(Locale.ROOT);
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

    private static LocalDate toLocalDate(Object value) {
        if (value instanceof Date date) {
            return date.toLocalDate();
        }
        if (value instanceof LocalDate localDate) {
            return localDate;
        }
        throw new IllegalStateException(
                "Unexpected date type from database: " + value.getClass().getName());
    }
}
