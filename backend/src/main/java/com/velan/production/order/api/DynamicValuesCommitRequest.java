package com.velan.production.order.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record DynamicValuesCommitRequest(
        @NotNull(message = "importBatchId is required")
        UUID importBatchId) {
}
