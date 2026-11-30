package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.UUID;

public record ParameterOptionReorderRequest(
        @NotEmpty(message = "optionIds is required")
        List<UUID> optionIds) {
}
