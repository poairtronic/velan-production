package com.velan.production.execution.internal.domain.operationcontrol;

import java.util.List;
import java.util.UUID;

public record OperationControlResult(
        OperationControlType controlType,
        List<UUID> affectedPieceIds,
        List<UUID> affectedPieceOperationIds,
        List<UUID> createdStepIds,
        List<UUID> completedPieceIds
) {
}
