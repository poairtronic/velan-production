package com.velan.production.execution.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.UUID;

public record ReassignFromInactiveRequest(
        @NotNull(message = "fromOperatorId is required")
        UUID fromOperatorId,
        @NotNull(message = "toOperatorId is required")
        UUID toOperatorId,
        LocalDate fromDate,
        LocalDate toDate,
        @NotBlank(message = "reason is required")
        String reason) {
}
