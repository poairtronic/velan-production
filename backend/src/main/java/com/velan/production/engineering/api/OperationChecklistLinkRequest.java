package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record OperationChecklistLinkRequest(
        @NotNull(message = "checklistId is required")
        UUID checklistId) {
}
