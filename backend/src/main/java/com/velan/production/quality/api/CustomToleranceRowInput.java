package com.velan.production.quality.api;

import java.math.BigDecimal;

public record CustomToleranceRowInput(
        String parameterName,
        BigDecimal minValue,
        BigDecimal maxValue,
        BigDecimal targetValue) {
}
