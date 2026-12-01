package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record TemplateApplyPreviewRequest(
        @NotNull Long version,
        @NotNull List<UUID> operationIds) {
}
