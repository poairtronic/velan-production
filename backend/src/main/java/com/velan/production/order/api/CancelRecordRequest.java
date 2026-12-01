package com.velan.production.order.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record CancelRecordRequest(
        @NotBlank(message = "reason is required")
        String reason,
        @NotNull(message = "version is required")
        Long version) {
}
