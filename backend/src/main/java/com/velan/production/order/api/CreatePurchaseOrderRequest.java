package com.velan.production.order.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreatePurchaseOrderRequest(
        @NotBlank(message = "poNumber is required")
        @Size(max = 64, message = "poNumber must be at most 64 characters")
        String poNumber) {
}
