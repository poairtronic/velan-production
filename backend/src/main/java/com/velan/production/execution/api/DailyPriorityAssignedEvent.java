package com.velan.production.execution.api;

import java.util.UUID;

public record DailyPriorityAssignedEvent(
        UUID assigneeId,
        UUID entryId,
        UUID sectionId,
        int itemCount
) {
}
