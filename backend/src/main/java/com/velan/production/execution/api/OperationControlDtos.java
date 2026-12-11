package com.velan.production.execution.api;

import com.velan.production.execution.internal.domain.operationcontrol.OperationControlResult;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public final class OperationControlDtos {

    private OperationControlDtos() {
    }

    public record BypassRequest(
            List<UUID> pieceIds,
            UUID scProductId,
            UUID snapshotStepId,
            String reason
    ) {
    }

    public record ReopenRequest(
            List<UUID> pieceIds,
            UUID scProductId,
            UUID snapshotStepId,
            String reason
    ) {
    }

    public record DynamicParamInput(
            UUID parameterId,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal targetValue
    ) {
    }

    public record AddOperationRequest(
            List<UUID> pieceIds,
            UUID scProductId,
            Integer insertPosition,
            UUID masterOperationId,
            List<DynamicParamInput> dynamicParameters,
            String reason
    ) {
    }

    public record ResequenceRequest(
            List<UUID> orderedStepIds,
            String reason
    ) {
    }

    public record OperationControlResponse(
            String controlType,
            int affectedPieceCount,
            List<UUID> affectedPieceIds,
            List<UUID> affectedPieceOperationIds,
            List<UUID> createdStepIds,
            List<UUID> completedPieceIds
    ) {
        public static OperationControlResponse from(OperationControlResult result) {
            return new OperationControlResponse(
                    result.controlType().name(),
                    result.affectedPieceIds().size(),
                    result.affectedPieceIds(),
                    result.affectedPieceOperationIds(),
                    result.createdStepIds(),
                    result.completedPieceIds());
        }
    }
}
