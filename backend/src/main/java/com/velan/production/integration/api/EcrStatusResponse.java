package com.velan.production.integration.api;

import com.velan.production.integration.api.domain.EcrConnectorMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Sanitized status snapshot of the ECR sender and outbox queue (no secrets or URLs).
 */
public record EcrStatusResponse(
        EcrConnectorMode mode,
        boolean enabled,
        String pollInterval,
        List<String> retryDelays,
        Map<String, Long> countsByStatus,
        long attentionCount,
        Instant oldestPendingOrRetryAt,
        Long oldestPendingOrRetryAgeSeconds,
        Instant lastPublishedAt) {
}
