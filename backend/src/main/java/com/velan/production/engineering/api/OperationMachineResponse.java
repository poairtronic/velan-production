package com.velan.production.engineering.api;

import java.util.UUID;

public record OperationMachineResponse(
        UUID machineId,
        String code,
        String name,
        UUID sectionId,
        String sectionName,
        boolean active) {
}
