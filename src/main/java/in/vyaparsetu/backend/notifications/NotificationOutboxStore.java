package in.vyaparsetu.backend.notifications;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Repository
public class NotificationOutboxStore {

    private static final int BATCH_SIZE = 50;

    private final JpaQueryExecutor database;

    public NotificationOutboxStore(JpaQueryExecutor database) {
        this.database = database;
    }

    @Transactional
    public List<NotificationOutboxMessage> claimPending() {
        List<Object[]> rows = database.query(
                """
                        SELECT id, event_type, aggregate_id, recipient_user_id,
                               payload::text, attempt_count
                        FROM notification_outbox
                        WHERE attempt_count < 5
                          AND (
                              (
                                  status IN ('PENDING', 'FAILED')
                                  AND next_attempt_at <= CURRENT_TIMESTAMP
                              )
                              OR (
                                  status = 'PROCESSING'
                                  AND updated_at < CURRENT_TIMESTAMP - INTERVAL '10 minutes'
                              )
                          )
                        ORDER BY created_at
                        LIMIT ?
                        FOR UPDATE SKIP LOCKED
                        """,
                BATCH_SIZE);

        return markProcessing(rows);
    }

    @Transactional
    public NotificationOutboxMessage claimPending(long id) {
        List<Object[]> rows = database.query(
                """
                        SELECT id, event_type, aggregate_id, recipient_user_id,
                               payload::text, attempt_count
                        FROM notification_outbox
                        WHERE id = ?
                          AND attempt_count < 5
                          AND (
                              (
                                  status IN ('PENDING', 'FAILED')
                                  AND next_attempt_at <= CURRENT_TIMESTAMP
                              )
                              OR (
                                  status = 'PROCESSING'
                                  AND updated_at < CURRENT_TIMESTAMP - INTERVAL '10 minutes'
                              )
                          )
                        FOR UPDATE SKIP LOCKED
                        """,
                id);
        List<NotificationOutboxMessage> messages = markProcessing(rows);
        return messages.isEmpty() ? null : messages.get(0);
    }

    private List<NotificationOutboxMessage> markProcessing(List<Object[]> rows) {
        List<NotificationOutboxMessage> messages = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            long id = ((Number) row[0]).longValue();
            int attemptCount = ((Number) row[5]).intValue() + 1;
            database.execute(
                    """
                            UPDATE notification_outbox
                            SET status = 'PROCESSING', attempt_count = ?
                            WHERE id = ?
                            """,
                    attemptCount,
                    id);
            messages.add(new NotificationOutboxMessage(
                    id,
                    (String) row[1],
                    ((Number) row[2]).longValue(),
                    row[3] == null ? null : ((Number) row[3]).longValue(),
                    (String) row[4],
                    attemptCount));
        }
        return messages;
    }

    @Transactional(readOnly = true)
    public List<String> findRecipientTokens(NotificationOutboxMessage message) {
        List<Object[]> rows;
        if ("NEW_ORDER".equals(message.eventType())) {
            rows = database.query(
                    """
                            SELECT dt.fcm_token
                            FROM device_tokens dt
                            JOIN users u ON u.id = dt.user_id
                            JOIN roles r ON r.id = u.role_id
                            JOIN orders order_record ON order_record.id = ?
                            JOIN retailers retailer
                              ON retailer.id = order_record.retailer_id
                             AND retailer.owner_admin_id = u.id
                            WHERE r.code = 'ADMIN'
                              AND u.is_active
                              AND dt.is_active
                              AND dt.platform = 'ANDROID'
                            """,
                    message.aggregateId());
        } else if ("PRODUCT_PRICE_UPDATED".equals(message.eventType())) {
            rows = database.query(
                    """
                            SELECT dt.fcm_token
                            FROM device_tokens dt
                            JOIN users u ON u.id = dt.user_id
                            JOIN roles r ON r.id = u.role_id
                            JOIN retailers retailer ON retailer.id = u.retailer_id
                            JOIN products product
                              ON product.id = ?
                             AND product.owner_admin_id = retailer.owner_admin_id
                            WHERE r.code = 'RETAILER'
                              AND u.is_active
                              AND retailer.is_active
                              AND retailer.deleted_at IS NULL
                              AND dt.is_active
                            """,
                    message.aggregateId());
        } else if ("ANNOUNCEMENT".equals(message.eventType())) {
            rows = database.query(
                    """
                            SELECT dt.fcm_token
                            FROM device_tokens dt
                            JOIN users u ON u.id = dt.user_id
                            JOIN roles r ON r.id = u.role_id
                            JOIN retailers retailer ON retailer.id = u.retailer_id
                            JOIN announcements announcement
                              ON announcement.id = ?
                             AND announcement.created_by = retailer.owner_admin_id
                            WHERE r.code = 'RETAILER'
                              AND u.is_active
                              AND retailer.is_active
                              AND retailer.deleted_at IS NULL
                              AND dt.is_active
                            """,
                    message.aggregateId());
        } else if (message.recipientUserId() != null) {
            rows = database.query(
                    """
                            SELECT dt.fcm_token
                            FROM device_tokens dt
                            JOIN users u ON u.id = dt.user_id
                            WHERE dt.user_id = ?
                              AND u.is_active
                              AND dt.is_active
                            """,
                    message.recipientUserId());
        } else {
            return List.of();
        }
        return rows.stream().map(row -> (String) row[0]).toList();
    }

    @Transactional
    public void markSent(long id) {
        database.execute(
                """
                        UPDATE notification_outbox
                        SET status = 'SENT', sent_at = CURRENT_TIMESTAMP,
                            last_error = NULL
                        WHERE id = ?
                        """,
                id);
    }

    @Transactional
    public void markFailed(NotificationOutboxMessage message, String error) {
        long retryDelaySeconds = Math.min(3600L, 30L << Math.min(message.attemptCount() - 1, 7));
        String safeError = error.length() > 2000 ? error.substring(0, 2000) : error;
        database.execute(
                """
                        UPDATE notification_outbox
                        SET status = 'FAILED', last_error = ?,
                            next_attempt_at = CURRENT_TIMESTAMP + (? * INTERVAL '1 second')
                        WHERE id = ?
                        """,
                safeError,
                retryDelaySeconds,
                message.id());
    }
}
