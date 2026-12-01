package com.velan.production.integration.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Full Admin-only detail view of an ECR outbox event including stored JSON payload.
 */
public record EcrOutboxDetailResponse(
        UUID id,
        String aggregateType,
        String aggregateId,
        String eventType,
        UUID scId,
        String status,
        int attempts,
        Integer lastHttpStatus,
        String lastError,
        String ecrReportNumber,
        String ecrReportId,
        Instant createdAt,
        Instant sentAt,
        Instant nextRetryAt,
        Instant attemptStartedAt,
        String payloadJson) {
}
