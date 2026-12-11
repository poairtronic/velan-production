package com.velan.production.integration.internal.domain;

import java.math.BigDecimal;

public record FailedParameterRow(
        String parameterName,
        String valueText,
        BigDecimal minValue,
        BigDecimal maxValue,
        BigDecimal targetValue) {
}
