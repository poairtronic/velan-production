package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.OperationKind;
import java.util.List;
import java.util.UUID;

/**
 * Public module interface providing the ordered OPERATION steps to freeze onto sc_product_template_steps
 * when a Designer selects a template or a Size Card starts (Phase 16+).
 */
public interface ProductTemplateSnapshotService {

    List<FrozenTemplateStep> getStepsToFreezeForProduct(UUID templateId);

    record FrozenTemplateStep(
            UUID sourceTemplateId,
            UUID sourceTemplateStepId,
            int position,
            UUID operationId,
            String operationCode,
            String operationName,
            OperationKind operationKind) {
    }
}
