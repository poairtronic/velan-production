package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotBlank;

public record StorageCleanupRetryRequest(
        @NotBlank(message = "Retry reason is required") String reason) {
}
