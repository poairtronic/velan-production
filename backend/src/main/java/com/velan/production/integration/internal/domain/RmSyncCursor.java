package com.velan.production.integration.internal.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Per-entity-type RM polling cursor state (`rm_sync_cursors`).
 */
public record RmSyncCursor(
        RmEntityType entityType,
        Instant lastCursor,
        Instant lastSuccessAt,
        Instant baselineCompletedAt,
        boolean lastPollFullSnapshot) {

    public RmSyncCursor {
        Objects.requireNonNull(entityType, "entityType must not be null");
    }

    public RmSyncCursor(RmEntityType entityType, Instant lastCursor, Instant lastSuccessAt) {
        this(entityType, lastCursor, lastSuccessAt, null, false);
    }

    public RmSyncCursor advance(Instant newCursor, Instant successAt) {
        return new RmSyncCursor(
                entityType,
                newCursor,
                Objects.requireNonNull(successAt, "successAt must not be null"),
                baselineCompletedAt,
                lastPollFullSnapshot);
    }
}
