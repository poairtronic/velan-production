package com.velan.production.integration.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Port exposing pending {@code MATERIAL_ISSUE} inbox events from {@code integration} to {@code order}.
 */
public interface RmMaterialInboxPort {

    record PendingMaterialIssueEvent(
            UUID id,
            String externalId,
            String externalRef,
            String payloadHash,
            String normalizedPayloadJson,
            int retryCount,
            Instant firstSeenAt) {
    }

    List<PendingMaterialIssueEvent> loadPendingMaterialIssueEvents(int limit);

    void markConsumed(UUID eventId, Instant consumedAt);

    default void markConsumedBatch(List<UUID> eventIds, Instant consumedAt) {
        for (UUID id : eventIds) {
            markConsumed(id, consumedAt);
        }
    }

    void markIgnored(UUID eventId, String reason, Instant ignoredAt);

    void markFailedOrRetry(UUID eventId, int currentRetryCount, String errorMessage, int maxRetries, Instant failedAt);
}
