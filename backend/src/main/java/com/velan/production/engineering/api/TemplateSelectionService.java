package com.velan.production.engineering.api;

import java.util.List;
import java.util.UUID;

/**
 * Public module interface for later phases (Phase 16+ SC intake and Designer template selection).
 */
public interface TemplateSelectionService {

    List<SelectableTemplateSummary> listSelectableTemplates();

    TemplateStartabilityResponse checkStartability(UUID templateId);

    record SelectableTemplateSummary(
            UUID id,
            String code,
            String name,
            String description,
            long stepCount,
            List<ProcessTemplateStepResponse> steps) {
    }
}
