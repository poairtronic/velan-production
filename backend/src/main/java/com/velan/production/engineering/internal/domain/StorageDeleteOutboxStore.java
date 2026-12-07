package com.velan.production.engineering.internal.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface StorageDeleteOutboxStore {

    record StorageDeleteOutboxEvent(
            UUID id,
            String aggregateId,
            String payloadJson,
            String status,
            int attempts,
            Instant nextRetryAt,
            Instant attemptStartedAt,
            Instant createdAt,
            Instant sentAt,
            String lastError,
            UUID scId) {
    }

    int recoverStaleInFlight(Instant staleBefore, Instant now, String reason);

    List<StorageDeleteOutboxEvent> claimBatch(int batchSize, Instant now);

    void releaseUnprocessed(List<UUID> ids, Instant now);

    void markPublished(UUID id, Instant sentAt);

    void scheduleRetry(UUID id, int newAttempts, Instant nextRetryAt, String error);

    void markDeadLetter(UUID id, int newAttempts, String error);

    Map<String, Long> countByStatus();

    Optional<Instant> findOldestPendingCreatedAt();

    List<StorageDeleteOutboxEvent> listDeadLetters(int offset, int limit);

    long countDeadLetters();

    Optional<StorageDeleteOutboxEvent> findById(UUID id);

    void resetDeadLetterForRetry(UUID id, Instant now);
}
