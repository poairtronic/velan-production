package com.velan.production.iam.api;

import jakarta.validation.constraints.Size;

public record ReasonRequest(
        @Size(max = 255, message = "Reason must not exceed 255 characters")
        String reason) {
}
