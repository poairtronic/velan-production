package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotNull;

public record ProcessTemplateVersionRequest(@NotNull Long version) {
}
