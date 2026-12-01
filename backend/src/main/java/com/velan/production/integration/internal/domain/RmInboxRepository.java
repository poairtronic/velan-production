package com.velan.production.integration.internal.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence port for {@code rm_inbox_events}.
 */
public interface RmInboxRepository {

    Optional<UUID> findIdByEntityAndHash(RmEntityType entityType, String externalId, String payloadHash);

    void touchLastSeen(UUID id, Instant seenAt);

    int markPendingAsSuperseded(RmEntityType entityType, String externalId, String reason);

    void insert(RmInboxEvent event);

    int nullRawPayloadOlderThan(Instant cutoff);
}
