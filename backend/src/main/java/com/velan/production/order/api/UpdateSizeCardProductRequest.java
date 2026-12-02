package com.velan.production.order.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateSizeCardProductRequest(
        @NotBlank(message = "productName is required")
        @Size(max = 150, message = "productName must be at most 150 characters")
        String productName,
        @NotNull(message = "quantity is required")
        @Min(value = 1, message = "quantity must be at least 1")
        @Max(value = 150, message = "quantity must be at most 150")
        Integer quantity,
        @NotNull(message = "version is required")
        Long version,
        Boolean confirmCreateNew,
        Boolean confirmOverwriteDynamicValues) {

    public UpdateSizeCardProductRequest(
            String productName, Integer quantity, Long version, Boolean confirmCreateNew) {
        this(productName, quantity, version, confirmCreateNew, null);
    }
}
