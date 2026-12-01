package com.velan.production.integration.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Inbox detail item for {@code GET /api/v1/admin/integrations/rm/inbox/{id}},
 * including {@code rawPayload} when not yet nulled by retention.
 */
public record RmInboxDetailResponse(
        UUID id,
        String entityType,
        String externalId,
        String externalRef,
        String payloadHash,
        String normalizedPayload,
        String rawPayload,
        String status,
        Instant firstSeenAt,
        Instant lastSeenAt,
        Instant consumedAt,
        String errorMessage) {
}
