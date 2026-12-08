package com.velan.production.execution.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ReassignFromInactiveResponse(
        UUID fromOperatorId,
        UUID toOperatorId,
        int movedCount,
        List<DailyPriorityEntryResponse> movedEntries,
        List<SkippedReassignItem> skipped) {

    public record SkippedReassignItem(
            UUID entryId,
            LocalDate priorityDate,
            UUID scProductId,
            UUID snapshotStepId,
            String reason) {
    }
}
