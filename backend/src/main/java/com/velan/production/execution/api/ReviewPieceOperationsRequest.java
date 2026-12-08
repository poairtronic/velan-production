package com.velan.production.execution.api;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record ReviewPieceOperationsRequest(
        @NotNull(message = "entryId is required")
        UUID entryId,
        @NotEmpty(message = "pieceOperationIds must not be empty")
        @Size(max = 150, message = "At most 150 piece operations may be reviewed in one request")
        List<@NotNull(message = "pieceOperationId must not be null") UUID> pieceOperationIds) {
}
