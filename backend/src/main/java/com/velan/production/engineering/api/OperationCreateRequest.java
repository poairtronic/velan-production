package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.domain.OperationKind;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record OperationCreateRequest(
        @NotBlank(message = "Operation code is required")
        @Size(max = 64, message = "Operation code must not exceed 64 characters")
        String code,
        @NotBlank(message = "Operation name is required")
        @Size(max = 150, message = "Operation name must not exceed 150 characters")
        String name,
        @NotNull(message = "sectionId is required")
        UUID sectionId,
        @NotNull(message = "kind is required")
        OperationKind kind,
        UUID operationFamilyId) {

    public OperationCreateRequest(String code, String name, UUID sectionId, OperationKind kind) {
        this(code, name, sectionId, kind, null);
    }
}
