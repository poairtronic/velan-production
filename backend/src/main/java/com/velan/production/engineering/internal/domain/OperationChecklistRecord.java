package com.velan.production.engineering.internal.domain;

import java.util.UUID;

public record OperationChecklistRecord(
        UUID id,
        UUID operationId,
        UUID checklistId,
        String code,
        String name,
        int position,
        long parameterCount,
        boolean active) {
}
