package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record TemplateApplySaveRequest(
        @NotNull Long version,
        @NotBlank @Size(max = 150) String name,
        @Size(max = 500) String description,
        @NotNull List<UUID> operationIds,
        boolean applyToExisting,
        String previewToken) {
}
