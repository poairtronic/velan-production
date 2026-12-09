package com.velan.production.quality.api;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

public record DynamicLimitInput(
        UUID parameterId,
        BigDecimal minValue,
        BigDecimal maxValue,
        BigDecimal targetValue) {

    public DynamicLimitInput {
        Objects.requireNonNull(parameterId, "parameterId must not be null");
    }
}
