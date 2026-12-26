package com.velan.production.quality.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record SubmitQcPieceOperationsRequest(
        @NotNull UUID scProductId,
        @NotNull UUID snapshotStepId,
        @NotEmpty @Valid List<SubmitRowRef> pieceOperations) {

    public record SubmitRowRef(
            @NotNull UUID pieceOperationId,
            @NotNull Long version,
            String remark,
            List<CellInput> cells,
            String verdict) {

        public SubmitRowRef(UUID pieceOperationId, Long version, String remark, List<CellInput> cells) {
            this(pieceOperationId, version, remark, cells, null);
        }

        public SubmitRowRef(UUID pieceOperationId, Long version) {
            this(pieceOperationId, version, null, null, null);
        }
    }

    public record CellInput(
            @NotNull UUID stepParameterId,
            JsonNode value) {
    }
}
