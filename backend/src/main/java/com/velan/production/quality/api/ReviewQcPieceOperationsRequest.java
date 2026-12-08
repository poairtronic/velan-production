package com.velan.production.quality.api;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record ReviewQcPieceOperationsRequest(
        @NotNull UUID scProductId,
        @NotNull UUID snapshotStepId,
        @NotEmpty List<UUID> pieceOperationIds) {
}
