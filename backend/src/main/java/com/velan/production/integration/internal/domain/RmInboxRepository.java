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

    Optional<UUID> findIdByEntityAndHash(RmEntityType entityType, String externalId, String payloadHash);

    void touchLastSeen(UUID id, Instant seenAt);

    int markPendingAsSuperseded(RmEntityType entityType, String externalId, String reason);

    void insert(RmInboxEvent event);

    int nullRawPayloadOlderThan(Instant cutoff);

    List<InboxSummaryRow> summarizeCounts();

    Optional<Instant> findOldestPendingFirstSeenAt();

    PageQuery.PageResult<RmInboxEvent> findPage(
            RmEntityType entityType,
            RmInboxEventStatus status,
            String externalRefSearch,
            PageQuery pageQuery);

    Optional<RmInboxEvent> findById(UUID id);
}
