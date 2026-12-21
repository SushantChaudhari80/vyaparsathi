package in.vyaparsetu.backend.notifications;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class NotificationOutboxDispatchListener {

    private final NotificationOutboxWorker worker;

    public NotificationOutboxDispatchListener(NotificationOutboxWorker worker) {
        this.worker = worker;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void dispatch(NotificationOutboxCreatedEvent event) {
        worker.dispatchImmediately(event.outboxId());
    }
}
