package com.velan.production.order.api;

import jakarta.validation.constraints.NotNull;

public record ConvertSizeCardProductToSetRequest(
        @NotNull(message = "version is required")
        Long version,
        Boolean confirmOverwriteDynamicValues) {

    public ConvertSizeCardProductToSetRequest(Long version) {
        this(version, Boolean.FALSE);
    }
}
