package com.velan.production.quality.api;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record OpenQcPieceOperationsRequest(
        @NotNull(message = "scProductId is required")
        UUID scProductId,
        @NotNull(message = "snapshotStepId is required")
        UUID snapshotStepId,
        @NotEmpty(message = "pieceOperationIds must not be empty")
        @Size(max = 150, message = "At most 150 piece operations may be opened in one request")
        List<@NotNull(message = "pieceOperationId must not be null") UUID> pieceOperationIds) {
}
