package com.velan.production.notification.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface EmailOutboxStorePort {

    int recoverStaleInFlight(Instant staleBefore, String errorMessage, Instant now);

    List<EmailOutboxRow> claimBatch(int batchSize, Instant now);

    void markSent(UUID id, Instant sentAt);

    void scheduleRetry(UUID id, int attempts, Instant nextAttemptAt, String errorMessage, Instant now);

    void markDeadLetter(UUID id, int attempts, String errorMessage, Instant now);

    void markAmbiguous(UUID id, int attempts, String errorMessage, Instant now);

    int deleteOlderThan(Instant cutoff);

    enum Status {
        PENDING,
        IN_FLIGHT,
        SENT,
        RETRYABLE_FAILURE,
        DEAD_LETTER,
        AMBIGUOUS
    }

    record EmailOutboxRow(
            UUID id,
            UUID notificationId,
            UUID recipientUserId,
            String toEmail,
            String subject,
            String body,
            Status status,
            int attempts,
            Instant nextAttemptAt,
            String lastError,
            Instant sentAt,
            Instant createdAt,
            Instant updatedAt
    ) {
    }
}
