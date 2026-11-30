package com.velan.production.engineering.api;

import java.util.UUID;

public record ParameterOptionResponse(
        UUID id,
        UUID parameterId,
        String code,
        String label,
        int position,
        boolean active) {
}
