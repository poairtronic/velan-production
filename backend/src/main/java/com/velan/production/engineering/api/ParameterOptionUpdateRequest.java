package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ParameterOptionUpdateRequest(
        @NotBlank(message = "Option label is required")
        @Size(max = 150, message = "Option label must not exceed 150 characters")
        String label) {
}
