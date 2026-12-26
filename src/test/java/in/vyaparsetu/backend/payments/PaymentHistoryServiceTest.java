package in.vyaparsetu.backend.payments;

import in.vyaparsetu.backend.notifications.NotificationInboxStore;
import in.vyaparsetu.backend.notifications.NotificationOutboxCreatedEvent;
import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class PaymentHistoryServiceTest {

    @Test
    void retailerCollectionAllocatesOldestOrderBalancesFirst() {
        RecordingDatabase database = new RecordingDatabase();
        NotificationInboxStore notificationInbox = mock(NotificationInboxStore.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        PaymentHistoryService service = new PaymentHistoryService(
                database, notificationInbox, eventPublisher);

        var result = service.collectForRetailer(
                7L,
                3L,
                new BigDecimal("40.00"),
                "upi",
                LocalDate.of(2026, 12, 19),
                "UPI-123",
                null);

        @SuppressWarnings("unchecked")
        List<java.util.Map<String, Object>> allocations =
                (List<java.util.Map<String, Object>>) result.get("allocations");
        assertEquals(2, allocations.size());
        assertEquals(11L, allocations.get(0).get("orderId"));
        assertEquals(new BigDecimal("20.00"), allocations.get(0).get("amount"));
        assertEquals(12L, allocations.get(1).get("orderId"));
        assertEquals(new BigDecimal("20.00"), allocations.get(1).get("amount"));
        assertEquals(new BigDecimal("20.00"), result.get("remainingDue"));
        assertEquals(2, database.allocationWrites);
        assertEquals(2, database.orderUpdates);
        verify(notificationInbox).addRetailerPaymentCollected(
                201L, 4L, 101L, 7L, "40.00");
        verify(eventPublisher).publishEvent(new NotificationOutboxCreatedEvent(201L));
    }

    @Test
    void retailerCollectionRejectsAmountsAboveOutstandingDues() {
        RecordingDatabase database = new RecordingDatabase();
        PaymentHistoryService service = new PaymentHistoryService(
                database,
                mock(NotificationInboxStore.class),
                mock(ApplicationEventPublisher.class));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.collectForRetailer(
                        7L,
                        3L,
                        new BigDecimal("61.00"),
                        null,
                        null,
                        null,
                        null));

        assertEquals(0, database.transactionInserts);
        assertEquals(0, database.allocationWrites);
    }

    @Test
    void historyIncludesPurchasedAndPaidEntriesForUiFiltering() {
        HistoryDatabase database = new HistoryDatabase();
        PaymentHistoryService service = new PaymentHistoryService(
                database,
                mock(NotificationInboxStore.class),
                mock(ApplicationEventPublisher.class));

        List<Map<String, Object>> history = service.history(
                7L,
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31),
                100,
                0);

        assertEquals(2, history.size());
        assertEquals("PURCHASED", history.get(0).get("entryType"));
        assertEquals("PURCHASED-11", history.get(0).get("entryId"));
        assertEquals(11L, history.get(0).get("orderId"));
        assertNull(history.get(0).get("paymentId"));
        assertEquals("PAID", history.get(1).get("entryType"));
        assertEquals("PAID-101", history.get(1).get("entryId"));
        assertEquals(101L, history.get(1).get("paymentId"));
        assertTrue(database.lastSql.contains("UNION ALL"));
        assertTrue(database.lastSql.contains("h.entry_type"));
        assertTrue(database.lastSql.contains("h.entry_date >= ?"));
        assertTrue(database.lastSql.contains("h.entry_date <= ?"));
        assertEquals(List.of(
                7L,
                Date.valueOf(LocalDate.of(2026, 12, 1)),
                Date.valueOf(LocalDate.of(2026, 12, 31)),
                100,
                0), database.lastParameters);
    }

    @Test
    void adminHistoryFiltersEntriesToTheOwningAdmin() {
        HistoryDatabase database = new HistoryDatabase();
        PaymentHistoryService service = new PaymentHistoryService(
                database,
                mock(NotificationInboxStore.class),
                mock(ApplicationEventPublisher.class));

        service.history(null, 19L, null, null, 100, 0);

        assertTrue(database.lastSql.contains("tenant_retailer.owner_admin_id = ?"));
        assertEquals(19L, database.lastParameters.get(0));
    }

    private static final class RecordingDatabase extends JpaQueryExecutor {
        private int transactionInserts;
        private int allocationWrites;
        private int orderUpdates;

        @Override
        public List<Object[]> query(String sql, Object... parameters) {
            if (sql.contains("FROM retailers")) {
                return List.<Object[]>of(new Object[]{7L, 4L});
            }
            if (sql.contains("FROM orders")) {
                return List.of(
                        new Object[]{11L, "ORDER-11", new BigDecimal("50.00"), new BigDecimal("30.00")},
                        new Object[]{12L, "ORDER-12", new BigDecimal("40.00"), BigDecimal.ZERO});
            }
            throw new AssertionError("Unexpected query: " + sql);
        }

        @Override
        public long insertAndGetId(String sql, Object... parameters) {
            if (sql.contains("INSERT INTO payment_transactions")) {
                transactionInserts++;
                return 101L;
            }
            if (sql.contains("INSERT INTO notification_outbox")) {
                return 201L;
            }
            throw new AssertionError("Unexpected insert: " + sql);
        }

        @Override
        public int execute(String sql, Object... parameters) {
            if (sql.contains("INSERT INTO payment_allocations")) {
                allocationWrites++;
            } else if (sql.contains("UPDATE orders")) {
                orderUpdates++;
            }
            return 1;
        }
    }

    private static final class HistoryDatabase extends JpaQueryExecutor {
        private String lastSql;
        private List<Object> lastParameters;

        @Override
        public List<Object[]> query(String sql, Object... parameters) {
            lastSql = sql;
            lastParameters = List.of(parameters);
            return List.of(
                    new Object[]{
                            "PURCHASED",
                            "PURCHASED-11",
                            null,
                            11L,
                            7L,
                            "Retailer",
                            new BigDecimal("50.00"),
                            null,
                            Date.valueOf(LocalDate.of(2026, 12, 19)),
                            null,
                            "Order placed",
                            null,
                            null,
                            Timestamp.from(Instant.parse("2026-12-19T10:00:00Z")),
                            "ORDER-11"
                    },
                    new Object[]{
                            "PAID",
                            "PAID-101",
                            101L,
                            null,
                            7L,
                            "Retailer",
                            new BigDecimal("20.00"),
                            "CASH",
                            Date.valueOf(LocalDate.of(2026, 12, 19)),
                            null,
                            null,
                            3L,
                            "Admin",
                            Timestamp.from(Instant.parse("2026-12-19T11:00:00Z")),
                            "ORDER-11"
                    });
        }
    }
}
