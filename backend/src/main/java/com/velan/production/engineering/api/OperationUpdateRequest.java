package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.OperationKind;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record OperationUpdateRequest(
        @NotBlank(message = "Operation name is required")
        @Size(max = 150, message = "Operation name must not exceed 150 characters")
        String name,
        @NotNull(message = "sectionId is required")
        UUID sectionId,
        @NotNull(message = "kind is required")
        OperationKind kind,
        UUID operationFamilyId) {

    public OperationUpdateRequest(String name, UUID sectionId, OperationKind kind) {
        this(name, sectionId, kind, null);
    }
}
