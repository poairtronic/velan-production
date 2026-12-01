package com.velan.production.engineering.internal.domain;

import java.util.UUID;

public record ProcessTemplateStepViewRecord(
        UUID id,
        UUID templateId,
        int position,
        TemplateNodeType nodeType,
        UUID operationId,
        String operationCode,
        String operationName,
        OperationKind operationKind,
        UUID sectionId,
        String sectionName,
        boolean operationActive) {
}
