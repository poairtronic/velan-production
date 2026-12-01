package com.velan.production.engineering.internal.domain;

import com.velan.production.shared.error.MasterDataErrors;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable domain record for an ordered step inside a process template.
 * Per Phase 15 owner decisions, master template steps only reference operations (node_type = OPERATION).
 */
public record ProcessTemplateStep(
        UUID id,
        UUID templateId,
        int position,
        TemplateNodeType nodeType,
        UUID operationId) {

    public ProcessTemplateStep {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(templateId, "templateId must not be null");
        Objects.requireNonNull(nodeType, "nodeType must not be null");
        if (position < 1) {
            throw MasterDataErrors.businessRule("Template step position must be >= 1");
        }
        if (nodeType != TemplateNodeType.OPERATION) {
            throw MasterDataErrors.businessRule("Process template steps must have nodeType OPERATION");
        }
        if (operationId == null) {
            throw MasterDataErrors.businessRule("operationId is required for OPERATION template steps");
        }
    }

    public static ProcessTemplateStep ofOperation(UUID id, UUID templateId, int position, UUID operationId) {
        return new ProcessTemplateStep(id, templateId, position, TemplateNodeType.OPERATION, operationId);
    }
}
