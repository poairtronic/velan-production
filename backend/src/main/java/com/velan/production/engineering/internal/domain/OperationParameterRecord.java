package com.velan.production.engineering.internal.domain;

import java.util.UUID;

public record OperationParameterRecord(
        UUID id,
        UUID operationId,
        UUID parameterId,
        String code,
        String name,
        ParameterKind kind,
        ParameterDataType dataType,
        String unit,
        int position,
        boolean active) {
}
