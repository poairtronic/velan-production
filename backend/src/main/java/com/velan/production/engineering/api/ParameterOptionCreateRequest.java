package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ParameterOptionCreateRequest(
        @NotBlank(message = "Option code is required")
        @Size(max = 64, message = "Option code must not exceed 64 characters")
        String code,
        @NotBlank(message = "Option label is required")
        @Size(max = 150, message = "Option label must not exceed 150 characters")
        String label) {
}
