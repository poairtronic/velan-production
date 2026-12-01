package com.velan.production.integration.api;

import java.time.Instant;
import java.util.Map;

/**
 * Aggregate inbox counts and oldest PENDING age for {@code GET /api/v1/admin/integrations/rm/inbox/summary}.
 * Contains no payload data.
 */
public record RmInboxSummaryResponse(
        Map<String, Map<String, Long>> countsByEntityAndStatus,
        Instant oldestPendingAt,
        Long oldestPendingAgeSeconds) {
}
