package com.velan.production.execution.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record CopyDailyPriorityResponse(
        LocalDate sourceDate,
        LocalDate targetDate,
        int copiedCount,
        List<DailyPriorityEntryResponse> createdEntries,
        List<SkippedCopyItem> skipped) {

    public record SkippedCopyItem(
            UUID sourceEntryId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID operatorId,
            String reason) {
    }
}
