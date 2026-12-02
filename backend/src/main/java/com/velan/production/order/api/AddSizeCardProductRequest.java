package com.velan.production.order.api;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record AddSizeCardProductRequest(
        @NotBlank(message = "productName is required")
        @Size(max = 150, message = "productName must be at most 150 characters")
        String productName,
        @NotNull(message = "quantity is required")
        @Min(value = 1, message = "quantity must be at least 1")
        @Max(value = 300, message = "quantity must be at most 300")
        Integer quantity,
        Boolean confirmCreateNew,
        Boolean set) {

    public AddSizeCardProductRequest(String productName, Integer quantity, Boolean confirmCreateNew) {
        this(productName, quantity, confirmCreateNew, null);
    }

    @AssertTrue(message = "quantity must be at most 150 for non-set products")
    public boolean isQuantityWithinPlainLimit() {
        return Boolean.TRUE.equals(set) || quantity == null || quantity <= 150;
    }
}
