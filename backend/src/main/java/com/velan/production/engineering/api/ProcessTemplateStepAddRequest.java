package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ProcessTemplateStepAddRequest(
        @NotNull Long version,
        @NotNull UUID operationId,
        Integer position) {
}
