package in.vyaparsetu.backend.payments;

import in.vyaparsetu.backend.persistence.JpaQueryExecutor;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PaymentHistoryServiceTest {

    @Test
    void retailerCollectionAllocatesOldestOrderBalancesFirst() {
        RecordingDatabase database = new RecordingDatabase();
        PaymentHistoryService service = new PaymentHistoryService(database);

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
    }

    @Test
    void retailerCollectionRejectsAmountsAboveOutstandingDues() {
        RecordingDatabase database = new RecordingDatabase();
        PaymentHistoryService service = new PaymentHistoryService(database);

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

    private static final class RecordingDatabase extends JpaQueryExecutor {
        private int transactionInserts;
        private int allocationWrites;
        private int orderUpdates;

        @Override
        public List<Object[]> query(String sql, Object... parameters) {
            if (sql.contains("FROM retailers")) {
                return List.<Object[]>of(new Object[]{7L});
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
            transactionInserts++;
            return 101L;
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
}
