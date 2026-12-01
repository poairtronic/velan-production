package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.RmConnectorMode;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Read-only snapshot of RM connector configuration and latest sync run status.
 */
public record RmSyncStatusSnapshot(
        RmConnectorMode mode,
        boolean enabled,
        Map<String, Instant> lastSuccessByEntity,
        String lastRunStatus,
        Instant lastRunStartedAt,
        Instant lastRunFinishedAt,
        String lastRunError) {

    public RmSyncStatusSnapshot {
        Objects.requireNonNull(mode, "mode must not be null");
        lastSuccessByEntity = lastSuccessByEntity == null ? Map.of() : Map.copyOf(lastSuccessByEntity);
    }
}
