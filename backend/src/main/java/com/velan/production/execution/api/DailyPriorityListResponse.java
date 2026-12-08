package com.velan.production.execution.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record DailyPriorityListResponse(
        LocalDate priorityDate,
        UUID operatorId,
        List<DailyPriorityEntryResponse> entries) {
}
