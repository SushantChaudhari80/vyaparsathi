package in.vyaparsetu.backend.notifications;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.Notification;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class FirebaseNotificationSender {

    private final FirebaseMessaging messaging;
    private final ObjectMapper objectMapper;

    public FirebaseNotificationSender(FirebaseApp firebaseApp, ObjectMapper objectMapper) {
        this.messaging = FirebaseMessaging.getInstance(firebaseApp);
        this.objectMapper = objectMapper;
    }

    public BatchResponse send(NotificationOutboxMessage event, List<String> tokens)
            throws FirebaseMessagingException, JsonProcessingException {
        JsonNode payload = objectMapper.readTree(event.payload());
        String title;
        String body;
        Map<String, String> data = new HashMap<>();
        data.put("type", event.eventType());

        switch (event.eventType()) {
            case "NEW_ORDER" -> {
                String orderNumber = payload.path("orderNumber")
                        .asText("Order " + event.aggregateId());
                String retailerName = payload.path("retailerName").asText("a retailer");
                title = "New order received";
                body = orderNumber + " was placed by " + retailerName + ".";
                data.put("orderId", Long.toString(event.aggregateId()));
                data.put("orderNumber", orderNumber);
                data.put("retailerName", retailerName);
            }
            case "ORDER_STATUS_UPDATED" -> {
                String orderNumber = payload.path("orderNumber")
                        .asText("Order " + event.aggregateId());
                String status = payload.path("status").asText();
                title = "Order status updated";
                body = orderNumber + " is now " + status + ".";
                data.put("orderId", Long.toString(event.aggregateId()));
                data.put("orderNumber", orderNumber);
                data.put("status", status);
            }
            case "ORDER_PAYMENT_ADDED" -> {
                String orderNumber = payload.path("orderNumber")
                        .asText("Order " + event.aggregateId());
                String amount = payload.path("amount").asText();
                title = "Payment added";
                body = "A payment of " + amount + " was added to " + orderNumber + ".";
                data.put("orderId", Long.toString(event.aggregateId()));
                data.put("orderNumber", orderNumber);
                data.put("amount", amount);
            }
            case "RETAILER_PAYMENT_COLLECTED" -> {
                String amount = payload.path("amount").asText();
                title = "Payment collected";
                body = "A payment of " + amount + " was collected for your account.";
                data.put("paymentId", Long.toString(event.aggregateId()));
                data.put("retailerId", payload.path("retailerId").asText());
                data.put("amount", amount);
            }
            case "PRODUCT_PRICE_UPDATED" -> {
                String productName = payload.path("productName").asText();
                String newPrice = payload.path("newPrice").asText();
                title = "📢 महत्त्वाची सूचना";
                body = "नमस्कार ग्राहकांनो,\n"
                        + "आमच्या " + productName
                        + " या उत्पादनाच्या किमतीत बदल करण्यात आला आहे.\n"
                        + "नवीन किंमत: " + newPrice + "\n"
                        + "कृपया पुढील ऑर्डर देताना नवीन किंमत लक्षात घ्यावी.\n"
                        + "धन्यवाद! 🙏";
                data.put("productId", Long.toString(event.aggregateId()));
                data.put("productName", productName);
                data.put("newPrice", newPrice);
            }
            case "ANNOUNCEMENT" -> {
                title = payload.path("title").asText();
                body = payload.path("body").asText();
                data.put(
                        "announcementId",
                        payload.path("announcementId").asText(Long.toString(event.aggregateId())));
            }
            default -> throw new IllegalArgumentException(
                    "Unsupported notification event: " + event.eventType());
        }

        MulticastMessage message = MulticastMessage.builder()
                .addAllTokens(tokens)
                .setNotification(Notification.builder().setTitle(title).setBody(body).build())
                .putAllData(data)
                .build();
        return messaging.sendEachForMulticast(message);
    }
}
