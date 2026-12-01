package com.velan.production.integration.internal.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence port for {@code rm_sync_cursors}.
 */
public interface RmSyncCursorRepository {

    Optional<RmSyncCursor> findByEntityType(RmEntityType entityType);

    List<RmSyncCursor> findAll();

    void upsertSuccess(RmEntityType entityType, Instant lastCursor, Instant lastSuccessAt);
}
