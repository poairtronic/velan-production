package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.OperationKind;
import java.util.UUID;

public record ProcessTemplateStepResponse(
        UUID id,
        int position,
        UUID operationId,
        String operationCode,
        String operationName,
        OperationKind operationKind,
        UUID sectionId,
        String sectionName,
        boolean operationActive) {
}
