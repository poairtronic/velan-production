package com.velan.production.execution.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ReorderDailyPriorityRequest(
        @NotNull(message = "operatorId is required")
        UUID operatorId,
        @NotNull(message = "priorityDate is required")
        LocalDate priorityDate,
        @NotEmpty(message = "items must not be empty")
        @Valid
        List<ReorderItem> items) {

    public record ReorderItem(
            @NotNull(message = "id is required")
            UUID id,
            @Min(value = 0, message = "version must be >= 0")
            long version) {
    }
}
