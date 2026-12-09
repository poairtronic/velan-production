package com.velan.production.quality.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record ReleaseQcPieceOperationsRequest(
        @NotNull UUID scProductId,
        @NotNull UUID snapshotStepId,
        @NotEmpty List<@NotNull UUID> pieceOperationIds,
        @NotBlank String reason) {
}
