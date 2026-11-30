package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.UUID;

public record OperationChecklistReorderRequest(
        @NotEmpty(message = "checklistIds is required")
        List<UUID> checklistIds) {
}
