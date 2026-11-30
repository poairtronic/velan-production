package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record MasterDataStatusRequest(
        @NotNull(message = "Active status is required")
        Boolean active,
        @Size(max = 255, message = "Reason must not exceed 255 characters")
        String reason) {
}
