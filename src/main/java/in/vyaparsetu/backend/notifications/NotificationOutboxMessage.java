package in.vyaparsetu.backend.notifications;

record NotificationOutboxMessage(
        long id,
        String eventType,
        long aggregateId,
        Long recipientUserId,
        String payload,
        int attemptCount) {
}
