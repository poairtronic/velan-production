package com.velan.production.order.api;

import java.util.UUID;

public record ProductSnapshotStepResponse(
        UUID id,
        int stepOrder,
        String nodeType,
        UUID operationId,
        String operationCode,
        String operationName,
        UUID sourceTemplateId,
        UUID sourceTemplateStepId,
        String nodeStatus) {
}
