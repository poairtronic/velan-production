package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record ProcessTemplateStepsReorderRequest(
        @NotNull Long version,
        @NotNull List<UUID> stepIds) {
}
