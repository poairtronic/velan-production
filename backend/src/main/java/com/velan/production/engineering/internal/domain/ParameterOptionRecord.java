package com.velan.production.engineering.internal.domain;

import java.util.UUID;

public record ParameterOptionRecord(
        UUID id,
        UUID parameterId,
        String code,
        String label,
        int position,
        boolean active) {
}
