package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import java.util.List;
import java.util.UUID;

public record TemplateStartabilityResponse(
        UUID templateId,
        ProcessTemplateStatus status,
        boolean startable,
        boolean needsAttention,
        long stepCount,
        List<String> reasons) {
}
