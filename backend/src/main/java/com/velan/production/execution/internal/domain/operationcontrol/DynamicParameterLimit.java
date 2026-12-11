package com.velan.production.execution.internal.domain.operationcontrol;

import java.math.BigDecimal;
import java.util.UUID;

public record DynamicParameterLimit(
        UUID parameterId,
        BigDecimal minValue,
        BigDecimal maxValue,
        BigDecimal targetValue
) {
}
