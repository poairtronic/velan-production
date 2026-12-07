package com.velan.production.order.api;

import java.math.BigDecimal;
import java.util.UUID;

public record ToleranceParameterResponse(
        UUID parameterId,
        String code,
        String name,
        String dataType,
        String unit,
        String kind,
        BigDecimal staticValue,
        String staticText,
        BigDecimal min,
        BigDecimal target,
        BigDecimal max,
        boolean missing) {
}
