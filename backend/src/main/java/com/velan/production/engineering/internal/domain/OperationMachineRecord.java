package com.velan.production.engineering.internal.domain;

import java.util.UUID;

public record OperationMachineRecord(
        UUID id,
        UUID operationId,
        UUID machineId,
        String code,
        String name,
        UUID sectionId,
        String sectionName,
        boolean active) {
}
