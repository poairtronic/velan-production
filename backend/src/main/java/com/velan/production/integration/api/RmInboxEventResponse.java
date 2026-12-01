package com.velan.production.integration.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Inbox list item for {@code GET /api/v1/admin/integrations/rm/inbox} (omits {@code rawPayload}).
 */
public record RmInboxEventResponse(
        UUID id,
        String entityType,
        String externalId,
        String externalRef,
        String payloadHash,
        String normalizedPayload,
        String status,
        Instant firstSeenAt,
        Instant lastSeenAt,
        Instant consumedAt,
        String errorMessage) {
}
