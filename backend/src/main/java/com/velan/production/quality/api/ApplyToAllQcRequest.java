package com.velan.production.quality.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record ApplyToAllQcRequest(
        @NotNull(message = "scProductId is required")
        UUID scProductId,
        @NotNull(message = "snapshotStepId is required")
        UUID snapshotStepId,
        @NotNull(message = "sourcePieceOperationId is required")
        UUID sourcePieceOperationId,
        @Size(max = 150, message = "At most 150 target piece operations may be updated in one request")
        List<@NotNull @Valid TargetRowRef> targets,
        boolean overwrite) {

    public record TargetRowRef(
            @NotNull(message = "pieceOperationId is required")
            UUID pieceOperationId,
            @NotNull(message = "version is required")
            Long version) {
    }
}
