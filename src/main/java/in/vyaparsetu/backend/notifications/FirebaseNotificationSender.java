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
        String orderNumber = payload.path("orderNumber").asText("Order " + event.aggregateId());
        String title;
        String body;
        Map<String, String> data = new HashMap<>();
        data.put("type", event.eventType());
        data.put("orderId", Long.toString(event.aggregateId()));
        data.put("orderNumber", orderNumber);

        switch (event.eventType()) {
            case "NEW_ORDER" -> {
                title = "New order received";
                body = orderNumber + " was placed.";
            }
            case "ORDER_STATUS_UPDATED" -> {
                String status = payload.path("status").asText();
                title = "Order status updated";
                body = orderNumber + " is now " + status + ".";
                data.put("status", status);
            }
            case "ORDER_PAYMENT_ADDED" -> {
                String amount = payload.path("amount").asText();
                title = "Payment added";
                body = "A payment of " + amount + " was added to " + orderNumber + ".";
                data.put("amount", amount);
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
