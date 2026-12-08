package com.velan.production.engineering.internal.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ParameterRecord(
        UUID id,
        String code,
        String name,
        ParameterKind kind,
        ParameterDataType dataType,
        String unit,
        BigDecimal expectedNumeric,
        Boolean expectedBool,
        UUID expectedOptionId,
        boolean active,
        long usageCount,
        Instant createdAt,
        Instant updatedAt,
        boolean isOptional) {

    public ParameterRecord(
            UUID id,
            String code,
            String name,
            ParameterKind kind,
            ParameterDataType dataType,
            String unit,
            BigDecimal expectedNumeric,
            Boolean expectedBool,
            UUID expectedOptionId,
            boolean active,
            long usageCount,
            Instant createdAt,
            Instant updatedAt) {
        this(id, code, name, kind, dataType, unit, expectedNumeric, expectedBool, expectedOptionId,
                active, usageCount, createdAt, updatedAt, false);
    }
}
