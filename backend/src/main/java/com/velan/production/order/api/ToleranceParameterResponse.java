package com.velan.production.order.api;

import java.math.BigDecimal;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record ToleranceParameterResponse(
        UUID parameterId,
        String code,
        String name,
        String dataType,
        String unit,
        String kind,
        int paramOrder,
        JsonNode options,
        BigDecimal staticValue,
        String staticText,
        Boolean expectedBool,
        String expectedOptionCode,
        String expectedOptionLabel,
        BigDecimal min,
        BigDecimal target,
        BigDecimal max,
        boolean missing) {
}
