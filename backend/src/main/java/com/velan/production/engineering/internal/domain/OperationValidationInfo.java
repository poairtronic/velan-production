package com.velan.production.engineering.internal.domain;

import java.util.UUID;

public record OperationValidationInfo(
        UUID id,
        String code,
        String name,
        boolean active,
        long effectiveParameterCount) {
}
