package com.velan.production.engineering.api;

import java.util.UUID;

public record OperationChecklistResponse(
        UUID checklistId,
        String code,
        String name,
        int position,
        long parameterCount,
        boolean active) {
}
