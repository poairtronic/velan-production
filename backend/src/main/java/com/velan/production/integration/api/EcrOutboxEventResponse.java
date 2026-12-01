package com.velan.production.integration.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Summary view of an ECR outbox event (never exposes payload).
 */
public record EcrOutboxEventResponse(
        UUID id,
        String aggregateType,
        String aggregateId,
        String status,
        int attempts,
        Integer lastHttpStatus,
        String lastError,
        String ecrReportNumber,
        Instant createdAt,
        Instant sentAt,
        Instant nextRetryAt,
        Instant attemptStartedAt) {
}
