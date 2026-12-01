package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.RmConnectorMode;
import java.time.Instant;
import java.util.Map;

/**
 * Admin/PM status response for {@code GET /api/v1/admin/integrations/rm/status}.
 * Never includes credentials, tokens, or base URLs.
 */
public record RmStatusResponse(
        RmConnectorMode mode,
        boolean enabled,
        String pollInterval,
        Instant nextScheduledRun,
        Map<String, Instant> lastSuccessByEntity,
        Map<String, Integer> consecutiveFailuresByEntity,
        String lastRunStatus,
        Instant lastRunStartedAt,
        Instant lastRunFinishedAt,
        String lastRunError) {
}
