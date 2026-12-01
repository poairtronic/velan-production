package com.velan.production.integration.internal.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable domain representation of an RM sync run (`rm_sync_history`).
 */
public record RmSyncRun(
        UUID id,
        String syncType,
        Instant startedAt,
        Instant finishedAt,
        RmSyncStatus status,
        int recordsRead,
        int recordsWritten,
        String errorMessage,
        UUID scId,
        Instant cursorBefore,
        Instant cursorAfter,
        RmSyncTriggerType triggerType,
        UUID triggeredBy,
        Long durationMs) {

    public RmSyncRun {
        Objects.requireNonNull(id, "id must not be null");
        if (syncType == null || syncType.isBlank()) {
            throw new IllegalArgumentException("syncType must not be blank");
        }
        Objects.requireNonNull(startedAt, "startedAt must not be null");
        Objects.requireNonNull(status, "status must not be null");
        if (recordsRead < 0) {
            throw new IllegalArgumentException("recordsRead must not be negative");
        }
        if (recordsWritten < 0) {
            throw new IllegalArgumentException("recordsWritten must not be negative");
        }
        Objects.requireNonNull(triggerType, "triggerType must not be null");
        if (durationMs != null && durationMs < 0) {
            throw new IllegalArgumentException("durationMs must not be negative");
        }
    }

    public static RmSyncRun start(
            UUID id,
            String syncType,
            Instant startedAt,
            Instant cursorBefore,
            RmSyncTriggerType triggerType,
            UUID triggeredBy,
            UUID scId) {
        return new RmSyncRun(
                id,
                syncType,
                startedAt,
                null,
                RmSyncStatus.STARTED,
                0,
                0,
                null,
                scId,
                cursorBefore,
                null,
                triggerType,
                triggeredBy,
                null);
    }

    public RmSyncRun completeSuccess(
            Instant finishedAt,
            int recordsRead,
            int recordsWritten,
            Instant cursorAfter,
            long durationMs) {
        return new RmSyncRun(
                id,
                syncType,
                startedAt,
                Objects.requireNonNull(finishedAt, "finishedAt must not be null"),
                RmSyncStatus.SUCCESS,
                recordsRead,
                recordsWritten,
                null,
                scId,
                cursorBefore,
                cursorAfter,
                triggerType,
                triggeredBy,
                durationMs);
    }

    public RmSyncRun completeFailed(
            Instant finishedAt,
            int recordsRead,
            int recordsWritten,
            String errorMessage,
            long durationMs) {
        return new RmSyncRun(
                id,
                syncType,
                startedAt,
                Objects.requireNonNull(finishedAt, "finishedAt must not be null"),
                RmSyncStatus.FAILED,
                recordsRead,
                recordsWritten,
                errorMessage,
                scId,
                cursorBefore,
                cursorBefore,
                triggerType,
                triggeredBy,
                durationMs);
    }
}
