package com.velan.production.quality.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record SubmitQcPieceOperationsRequest(
        @NotNull UUID scProductId,
        @NotNull UUID snapshotStepId,
        @NotEmpty @Valid List<SubmitRowRef> pieceOperations) {

    public record SubmitRowRef(
            @NotNull UUID pieceOperationId,
            @NotNull Long version) {
    }
}
