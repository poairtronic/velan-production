package com.velan.production.report;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record DailyReportRun(
        UUID id,
        LocalDate reportDate,
        Status status,
        int attemptCount,
        String lastError,
        String storageKey,
        Instant generatedAt,
        Instant fileDeletedAt,
        Instant createdAt,
        Instant updatedAt) {

    public enum Status {
        PENDING,
        GENERATED,
        FAILED
    }
}
