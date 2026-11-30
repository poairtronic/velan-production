package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import java.util.UUID;

public record ChecklistParameterResponse(
        UUID parameterId,
        String code,
        String name,
        ParameterKind kind,
        ParameterDataType dataType,
        String unit,
        int position,
        boolean active) {
}
