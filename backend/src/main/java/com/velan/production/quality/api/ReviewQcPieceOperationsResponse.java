package com.velan.production.quality.api;

import com.velan.production.shared.tolerance.domain.ToleranceFlag;
import java.util.List;
import java.util.UUID;

public record ReviewQcPieceOperationsResponse(
        UUID scProductId,
        UUID snapshotStepId,
        List<CompletePieceItem> completePieces,
        List<IncompletePieceItem> incompletePieces,
        int staticMismatchCount,
        int outOfToleranceCount,
        List<FlaggedCellItem> flaggedCells) {

    public record CompletePieceItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            long version,
            String predictedOutcome) {
    }

    public record IncompletePieceItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            long version,
            String predictedOutcome,
            List<MissingParameterItem> missingRequiredParameters,
            String reason) {

        public IncompletePieceItem(
                UUID pieceOperationId,
                UUID pieceId,
                String serialNumber,
                long version,
                String predictedOutcome,
                List<MissingParameterItem> missingRequiredParameters) {
            this(pieceOperationId, pieceId, serialNumber, version, predictedOutcome, missingRequiredParameters, null);
        }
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
            String parameterCode,
            String parameterName,
            String result,
            ToleranceFlag toleranceFlag) {
    }
}
