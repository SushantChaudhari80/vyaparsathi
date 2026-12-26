package in.vyaparsetu.backend.notifications;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Repository
public class NotificationInboxStore {

    private final JpaQueryExecutor database;
    private final ObjectMapper objectMapper;

    public NotificationInboxStore(JpaQueryExecutor database, ObjectMapper objectMapper) {
        this.database = database;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public int addOrderPlaced(
            long outboxId,
            long orderId,
            String orderNumber,
            long retailerId) {
        return database.execute(
                """
                        INSERT INTO notifications(
                            source_outbox_id, recipient_user_id, event_type, title, body, data
                        )
                        SELECT ?, admin.id, 'NEW_ORDER', 'New order received',
                               'Order ' || ? || ' was placed by ' || retailer.business_name,
                               jsonb_build_object(
                                   'orderId', ?, 'orderNumber', ?, 'retailerId', retailer.id,
                                   'retailerName', retailer.business_name
                               )
                        FROM users admin
                        JOIN roles r ON r.id = admin.role_id AND r.code = 'ADMIN'
                        JOIN retailers retailer ON retailer.id = ?
                        WHERE admin.is_active AND retailer.is_active
                          AND retailer.owner_admin_id = admin.id
                          AND retailer.deleted_at IS NULL
                        """,
                outboxId,
                orderNumber,
                orderId,
                orderNumber,
                retailerId);
    }

    @Transactional
    public int addOrderStatus(
            long outboxId,
            Long recipientUserId,
            long orderId,
            String orderNumber,
            String status) {
        if (recipientUserId == null) {
            return 0;
        }
        return database.execute(
                """
                        INSERT INTO notifications(
                            source_outbox_id, recipient_user_id, event_type, title, body, data
                        )
                        SELECT ?, recipient.id, 'ORDER_STATUS_UPDATED', 'Order status updated',
                               'Order ' || ? || ' is now ' || ? || '.',
                               jsonb_build_object(
                                   'orderId', ?, 'orderNumber', ?, 'status', ?
                               )
                        FROM users recipient
                        JOIN roles r ON r.id = recipient.role_id AND r.code = 'RETAILER'
                        WHERE recipient.id = ? AND recipient.is_active
                        """,
                outboxId,
                orderNumber,
                status,
                orderId,
                orderNumber,
                status,
                recipientUserId);
    }

    @Transactional
    public int addPaymentCollected(
            long outboxId,
            Long recipientUserId,
            long orderId,
            String orderNumber,
            String amount) {
        if (recipientUserId == null) {
            return 0;
        }
        return database.execute(
                """
                        INSERT INTO notifications(
                            source_outbox_id, recipient_user_id, event_type, title, body, data
                        )
                        SELECT ?, recipient.id, 'ORDER_PAYMENT_ADDED', 'Payment collected',
                               'A payment of ' || ? || ' was collected for order ' || ? || '.',
                               jsonb_build_object(
                                   'orderId', ?, 'orderNumber', ?, 'amount', ?
                               )
                        FROM users recipient
                        JOIN roles r ON r.id = recipient.role_id AND r.code = 'RETAILER'
                        WHERE recipient.id = ? AND recipient.is_active
                        """,
                outboxId,
                amount,
                orderNumber,
                orderId,
                orderNumber,
                amount,
                recipientUserId);
    }

    @Transactional
    public int addRetailerPaymentCollected(
            long outboxId,
            long recipientUserId,
            long paymentId,
            long retailerId,
            String amount) {
        return database.execute(
                """
                        INSERT INTO notifications(
                            source_outbox_id, recipient_user_id, event_type, title, body, data
                        )
                        SELECT ?, recipient.id, 'RETAILER_PAYMENT_COLLECTED',
                               'Payment collected',
                               'A payment of ' || ? || ' was collected for your account.',
                               jsonb_build_object(
                                   'paymentId', ?, 'retailerId', ?, 'amount', ?
                               )
                        FROM users recipient
                        JOIN roles r ON r.id = recipient.role_id AND r.code = 'RETAILER'
                        JOIN retailers retailer ON retailer.id = recipient.retailer_id
                        WHERE recipient.id = ? AND recipient.is_active
                          AND retailer.id = ? AND retailer.is_active
                          AND retailer.deleted_at IS NULL
                        """,
                outboxId,
                amount,
                paymentId,
                retailerId,
                amount,
                recipientUserId,
                retailerId);
    }

    @Transactional
    public int addProductPriceUpdate(
            long outboxId,
            long productId,
            String productName,
            String newPrice,
            long ownerAdminId) {
        return database.execute(
                """
                        INSERT INTO notifications(
                            source_outbox_id, recipient_user_id, event_type, title, body, data
                        )
                        SELECT ?, retailer_user.id, 'PRODUCT_PRICE_UPDATED',
                               'Product price updated',
                               'The price of ' || ? || ' is now ' || ? || '.',
                               jsonb_build_object(
                                   'productId', ?, 'productName', ?, 'newPrice', ?
                               )
                        FROM users retailer_user
                        JOIN roles r
                          ON r.id = retailer_user.role_id AND r.code = 'RETAILER'
                        JOIN retailers retailer
                          ON retailer.id = retailer_user.retailer_id
                        WHERE retailer_user.is_active AND retailer.is_active
                          AND retailer.owner_admin_id = ?
                          AND retailer.deleted_at IS NULL
                        """,
                outboxId,
                productName,
                newPrice,
                productId,
                productName,
                newPrice,
                ownerAdminId);
    }

    @Transactional
    public int addAnnouncement(long outboxId, long announcementId) {
        return database.execute(
                """
                        INSERT INTO notifications(
                            source_outbox_id, recipient_user_id, event_type,
                            title, body, data
                        )
                        SELECT ?, retailer_user.id, 'ANNOUNCEMENT',
                               announcement.title, announcement.body,
                               jsonb_build_object('announcementId', announcement.id)
                        FROM announcements announcement
                        JOIN users retailer_user ON TRUE
                        JOIN roles r
                          ON r.id = retailer_user.role_id AND r.code = 'RETAILER'
                        JOIN retailers retailer
                          ON retailer.id = retailer_user.retailer_id
                        WHERE announcement.id = ? AND retailer_user.is_active
                          AND retailer.owner_admin_id = announcement.created_by
                          AND retailer.is_active AND retailer.deleted_at IS NULL
                        """,
                outboxId,
                announcementId);
    }

    @Transactional(readOnly = true)
    public long countForUser(long userId, boolean unreadOnly) {
        String sql = unreadOnly
                ? "SELECT COUNT(*) FROM notifications WHERE recipient_user_id = ? AND read_at IS NULL"
                : "SELECT COUNT(*) FROM notifications WHERE recipient_user_id = ?";
        return ((Number) database.value(sql, userId)).longValue();
    }

    @Transactional(readOnly = true)
    public List<NotificationItem> listForUser(
            long userId,
            int limit,
            int offset,
            boolean unreadOnly) {
        String unreadFilter = unreadOnly ? " AND read_at IS NULL" : "";
        List<Object[]> rows = database.query(
                """
                        SELECT id, event_type, title, body, data::text, created_at, read_at
                        FROM notifications
                        WHERE recipient_user_id = ?
                        """
                        + unreadFilter
                        + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                userId,
                limit,
                offset);

        List<NotificationItem> items = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            items.add(new NotificationItem(
                    ((Number) row[0]).longValue(),
                    (String) row[1],
                    (String) row[2],
                    (String) row[3],
                    parseData((String) row[4]),
                    toInstant(row[5]),
                    toInstant(row[6]),
                    row[6] != null));
        }
        return items;
    }

    @Transactional
    public int markRead(long userId, long notificationId) {
        return database.execute(
                """
                        UPDATE notifications
                        SET read_at = COALESCE(read_at, CURRENT_TIMESTAMP)
                        WHERE id = ? AND recipient_user_id = ?
                        """,
                notificationId,
                userId);
    }

    @Transactional
    public int markAllRead(long userId) {
        return database.execute(
                """
                        UPDATE notifications
                        SET read_at = CURRENT_TIMESTAMP
                        WHERE recipient_user_id = ? AND read_at IS NULL
                        """,
                userId);
    }

    private Map<String, Object> parseData(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored notification data is invalid", exception);
        }
    }

    private static Instant toInstant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime.toInstant();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant();
        }
        throw new IllegalStateException("Unsupported notification timestamp type");
    }

    public record NotificationItem(
            long id,
            String eventType,
            String title,
            String body,
            Map<String, Object> data,
            Instant createdAt,
            Instant readAt,
            boolean read) {
    }
}
