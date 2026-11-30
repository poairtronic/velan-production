package com.velan.production.vendor.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record VendorUpdateRequest(
        @NotBlank(message = "Vendor name is required")
        @Size(max = 150, message = "Vendor name must not exceed 150 characters")
        String name) {
}
