package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record OperationParameterLinkRequest(
        @NotNull(message = "parameterId is required")
        UUID parameterId) {
}
