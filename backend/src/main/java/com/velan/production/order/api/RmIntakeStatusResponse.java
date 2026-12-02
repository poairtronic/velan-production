package com.velan.production.order.api;

import com.velan.production.integration.api.domain.RmContractVersion;
import java.time.Instant;

/**
 * RM SC intake status &amp; baseline/registry summary for PM and Admin visibility.
 */
public record RmIntakeStatusResponse(
        boolean intakeEnabled,
        RmContractVersion contractVersion,
        int batchSize,
        int maxRetries,
        Instant lastPollCursor,
        Instant lastPollSuccessAt,
        Instant baselineCompletedAt,
        boolean lastPollFullSnapshot,
        long availableForImportCount,
        long baselineAvailableCount,
        long importedCount,
        long openAttentionCount) {
}
