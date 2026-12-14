package com.velan.production.notification.api;

import com.velan.production.notification.api.domain.EmailOutboxStatus;

import java.time.Instant;
import java.time.LocalDate;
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

    default boolean enqueueReportEmail(
            UUID recipientUserId,
            String toEmail,
            String subject,
            String body,
            String attachmentStorageKey,
            String attachmentFilename,
            LocalDate reportDate,
            boolean forceResend,
            Instant now) {
        return false;
    }

    record EmailOutboxRow(
            UUID id,
            UUID notificationId,
            UUID recipientUserId,
            String toEmail,
            String subject,
            String body,
            EmailOutboxStatus status,
            int attempts,
            Instant nextAttemptAt,
            String lastError,
            Instant sentAt,
            Instant createdAt,
            Instant updatedAt,
            String attachmentStorageKey,
            String attachmentFilename,
            LocalDate reportDate
    ) {
        public EmailOutboxRow(
                UUID id,
                UUID notificationId,
                UUID recipientUserId,
                String toEmail,
                String subject,
                String body,
                EmailOutboxStatus status,
                int attempts,
                Instant nextAttemptAt,
                String lastError,
                Instant sentAt,
                Instant createdAt,
                Instant updatedAt) {
            this(id, notificationId, recipientUserId, toEmail, subject, body, status, attempts,
                    nextAttemptAt, lastError, sentAt, createdAt, updatedAt, null, null, null);
        }
    }
}
