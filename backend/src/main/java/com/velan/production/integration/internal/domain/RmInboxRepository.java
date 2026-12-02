package com.velan.production.integration.internal.domain;

import com.velan.production.shared.persistence.PageQuery;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence port for {@code rm_inbox_events}.
 */
public interface RmInboxRepository {

    record InboxSummaryRow(
            RmEntityType entityType,
            RmInboxEventStatus status,
            long count) {
    }

    record ExistingInboxRow(
            UUID id,
            String externalId,
            String payloadHash,
            RmInboxEventStatus status) {
    }

    record PendingScInboxRow(
            UUID id,
            String externalId,
            String externalRef,
            String payloadHash,
            String normalizedPayloadJson,
            String rawPayloadJson,
            int retryCount,
            Instant firstSeenAt) {
    }

    record LatestScInboxRow(
            UUID id,
            String externalRef,
            RmInboxEventStatus status,
            String normalizedPayloadJson,
            String rawPayloadJson) {
    }

    record LatestScFullInboxRow(
            UUID id,
            String externalId,
            String externalRef,
            String payloadHash,
            String normalizedPayloadJson,
            String rawPayloadJson,
            RmInboxEventStatus status,
            int retryCount,
            Instant firstSeenAt) {
    }

    Optional<UUID> findIdByEntityAndHash(RmEntityType entityType, String externalId, String payloadHash);

    List<ExistingInboxRow> findExistingByExternalIds(RmEntityType entityType, List<String> externalIds);

    void touchLastSeen(UUID id, Instant seenAt);

    int touchLastSeenBatch(List<UUID> ids, Instant seenAt);

    int markPendingAsSuperseded(RmEntityType entityType, String externalId, String reason);

    int markPendingAsSupersededBatch(RmEntityType entityType, List<String> externalIds, String reason);

    void insert(RmInboxEvent event);

    int insertBatchIgnoreConflicts(List<RmInboxEvent> events);

    int nullRawPayloadOlderThan(Instant cutoff);

    List<InboxSummaryRow> summarizeCounts();

    Optional<Instant> findOldestPendingFirstSeenAt();

    PageQuery.PageResult<RmInboxEvent> findPage(
            RmEntityType entityType,
            RmInboxEventStatus status,
            String externalRefSearch,
            PageQuery pageQuery);

    Optional<RmInboxEvent> findById(UUID id);

    List<PendingScInboxRow> findPendingByEntityType(RmEntityType entityType, int limit);

    boolean existsPendingByEntityType(RmEntityType entityType);

    int markConsumedBatch(List<UUID> ids, Instant consumedAt);

    void updateRetryOrFail(UUID id, int newRetryCount, boolean markFailed, String errorMessage, Instant errorAt);

    Optional<LatestScInboxRow> lockLatestSizeCardEventForRequeue(String externalId);

    Optional<LatestScFullInboxRow> findLatestSizeCardEvent(String externalId);

    int markPendingConsumedByExternalId(RmEntityType entityType, String externalId, Instant consumedAt);

    int requeueEventToPending(UUID id);
}
