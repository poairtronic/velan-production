package com.velan.production.integration.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Sync run history row for {@code GET /api/v1/admin/integrations/rm/runs}.
 */
public record RmSyncRunResponse(
        UUID id,
        String syncType,
        String entityType,
        Instant startedAt,
        Instant finishedAt,
        String status,
        int recordsRead,
        int recordsWritten,
        String errorMessage,
        Instant cursorBefore,
        Instant cursorAfter,
        String triggerType,
        UUID triggeredBy,
        Long durationMs) {
}
