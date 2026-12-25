package com.velan.production.quality.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record SaveQcGridRequest(
        @NotNull(message = "scProductId is required")
        UUID scProductId,
        @NotNull(message = "snapshotStepId is required")
        UUID snapshotStepId,
        @NotEmpty(message = "rows must not be empty")
        @Size(max = 150, message = "At most 150 piece operations may be saved in one request")
        List<@NotNull @Valid RowInput> rows) {

    public record RowInput(
            @NotNull(message = "pieceOperationId is required")
            UUID pieceOperationId,
            @NotNull(message = "version is required")
            Long version,
            @NotNull(message = "cells must not be null")
            List<@NotNull @Valid CellInput> cells,
            String remark) {

        public RowInput(UUID pieceOperationId, Long version, List<CellInput> cells) {
            this(pieceOperationId, version, cells, null);
        }
    }

    public record CellInput(
            @NotNull(message = "stepParameterId is required")
            UUID stepParameterId,
            JsonNode value) {
    }
}
