package com.velan.production.report;

import com.velan.production.report.domain.DailyReportRunStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record DailyReportRun(
        UUID id,
        LocalDate reportDate,
        DailyReportRunStatus status,
        int attemptCount,
        String lastError,
        String storageKey,
        Instant generatedAt,
        Instant fileDeletedAt,
        Instant createdAt,
        Instant updatedAt) {
}
