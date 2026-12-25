package com.velan.production.quality.api;

import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record AssignQcPieceOperationsRequest(
        @NotNull UUID scProductId,
        @NotNull UUID snapshotStepId,
        UUID assigneeUserId,
        List<UUID> pieceOperationIds) {
}
