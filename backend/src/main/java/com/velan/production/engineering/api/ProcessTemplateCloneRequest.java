package com.velan.production.engineering.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ProcessTemplateCloneRequest(
        @NotBlank @Size(max = 150) String name,
        @Size(max = 64) String code,
        @Size(max = 500) String description) {
}
