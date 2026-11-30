package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record OperationMachineLinkRequest(
        @NotNull(message = "machineId is required")
        UUID machineId) {
}
