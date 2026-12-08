package com.velan.production.execution.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record SubmitPieceOperationsRequest(
        @NotNull(message = "entryId is required")
        UUID entryId,
        @NotEmpty(message = "pieceOperations must not be empty")
        @Size(max = 150, message = "At most 150 piece operations may be submitted in one request")
        List<@NotNull @Valid SubmitRowRef> pieceOperations) {

    public record SubmitRowRef(
            @NotNull(message = "pieceOperationId is required")
            UUID pieceOperationId,
            @NotNull(message = "version is required")
            Long version) {
    }
}
