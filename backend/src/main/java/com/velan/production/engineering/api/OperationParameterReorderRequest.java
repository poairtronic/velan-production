package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.UUID;

public record OperationParameterReorderRequest(
        @NotEmpty(message = "parameterIds is required")
        List<UUID> parameterIds) {
}
