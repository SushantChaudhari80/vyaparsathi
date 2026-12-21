package in.vyaparsetu.backend.notifications;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessagingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class NotificationOutboxWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(NotificationOutboxWorker.class);

    private final NotificationOutboxStore store;
    private final FirebaseNotificationSender sender;

    public NotificationOutboxWorker(
            NotificationOutboxStore store,
            FirebaseNotificationSender sender) {
        this.store = store;
        this.sender = sender;
    }

    @Scheduled(fixedDelayString = "${app.notifications.poll-delay-ms}")
    public void dispatchPending() {
        for (NotificationOutboxMessage event : store.claimPending()) {
            dispatch(event);
        }
    }

    public void dispatchImmediately(long outboxId) {
        NotificationOutboxMessage event = store.claimPending(outboxId);
        if (event != null) {
            dispatch(event);
        }
    }

    private void dispatch(NotificationOutboxMessage event) {
        try {
            List<String> tokens = store.findRecipientTokens(event);
            if (tokens.isEmpty()) {
                String error = "No active device tokens for notification recipient";
                store.markFailed(event, error);
                LOGGER.warn(
                        "FCM notification not sent: event={}, aggregateId={}, reason={}",
                        event.eventType(),
                        event.aggregateId(),
                        error);
                return;
            }

            BatchResponse response = sender.send(event, tokens);
            if (response.getSuccessCount() == 0) {
                String error = "Firebase rejected delivery to all " + tokens.size() + " devices";
                store.markFailed(event, error);
                LOGGER.error(
                        "FCM notification not sent: event={}, aggregateId={}, devices={}, failures={}",
                        event.eventType(),
                        event.aggregateId(),
                        tokens.size(),
                        response.getFailureCount());
                return;
            }

            store.markSent(event.id());
            LOGGER.info(
                    "FCM notification sent: event={}, aggregateId={}, delivered={}, failed={}",
                    event.eventType(),
                    event.aggregateId(),
                    response.getSuccessCount(),
                    response.getFailureCount());
        } catch (FirebaseMessagingException | JsonProcessingException exception) {
            store.markFailed(event, exception.getMessage() == null
                    ? exception.getClass().getSimpleName()
                    : exception.getMessage());
            LOGGER.error(
                    "FCM notification failed: event={}, aggregateId={}, attempt={}",
                    event.eventType(),
                    event.aggregateId(),
                    event.attemptCount(),
                    exception);
        } catch (RuntimeException exception) {
            store.markFailed(event, exception.getMessage() == null
                    ? exception.getClass().getSimpleName()
                    : exception.getMessage());
            LOGGER.error(
                    "FCM notification processing failed: event={}, aggregateId={}, attempt={}",
                    event.eventType(),
                    event.aggregateId(),
                    event.attemptCount(),
                    exception);
        }
    }
}
