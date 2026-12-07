package com.velan.production.engineering.api;

import java.time.Instant;
import java.util.UUID;

public record StorageCleanupDeadLetterResponse(
        UUID id,
        String aggregateId,
        String status,
        int attempts,
        String lastError,
        Instant createdAt,
        UUID scId) {
}
