package com.velan.production.vendor.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record VendorCreateRequest(
        @NotBlank(message = "Vendor code is required")
        @Size(max = 64, message = "Vendor code must not exceed 64 characters")
        String code,
        @NotBlank(message = "Vendor name is required")
        @Size(max = 150, message = "Vendor name must not exceed 150 characters")
        String name) {
}
