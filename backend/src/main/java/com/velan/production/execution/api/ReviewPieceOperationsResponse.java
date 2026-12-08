package com.velan.production.execution.api;

import com.velan.production.execution.internal.domain.ToleranceFlag;
import java.util.List;
import java.util.UUID;

public record ReviewPieceOperationsResponse(
        UUID entryId,
        List<CompletePieceItem> completePieces,
        List<IncompletePieceItem> incompletePieces,
        int staticMismatchCount,
        int outOfToleranceCount,
        List<FlaggedCellItem> flaggedCells) {

    public record CompletePieceItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            long version) {
    }

    public record IncompletePieceItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            long version,
            List<MissingParameterItem> missingRequiredParameters) {
    }

    public record MissingParameterItem(
            UUID stepParameterId,
            String code,
            String name,
            String dataType) {
    }

    public record FlaggedCellItem(
            UUID pieceOperationId,
            UUID stepParameterId,
            String code,
            String name,
            String result,
            ToleranceFlag toleranceFlag) {
    }
}
