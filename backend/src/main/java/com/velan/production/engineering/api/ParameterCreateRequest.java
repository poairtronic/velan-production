package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.UUID;

public record ParameterCreateRequest(
        @NotBlank(message = "Parameter code is required")
        @Size(max = 64, message = "Parameter code must not exceed 64 characters")
        String code,
        @NotBlank(message = "Parameter name is required")
        @Size(max = 150, message = "Parameter name must not exceed 150 characters")
        String name,
        @NotNull(message = "Parameter kind is required")
        ParameterKind kind,
        @NotNull(message = "Parameter dataType is required")
        ParameterDataType dataType,
        @Size(max = 32, message = "Unit must not exceed 32 characters")
        String unit,
        BigDecimal expectedNumeric,
        Boolean expectedBool,
        UUID expectedOptionId,
        Boolean isOptional) {

    public ParameterCreateRequest(
            String code,
            String name,
            ParameterKind kind,
            ParameterDataType dataType,
            String unit,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            UUID expectedOptionId) {
        this(code, name, kind, dataType, unit, expectedNumeric, expectedBool, expectedOptionId, null);
    }
}
