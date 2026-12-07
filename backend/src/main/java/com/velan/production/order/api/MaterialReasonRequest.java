package com.velan.production.order.api;

import jakarta.validation.constraints.NotBlank;

public record MaterialReasonRequest(
        @NotBlank(message = "reason is required") String reason) {
}
