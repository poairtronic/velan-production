package com.velan.production.execution.internal.domain.operationcontrol;

import java.util.List;
import java.util.UUID;

public record AddOperationCommand(
        List<UUID> pieceIds,
        UUID scProductId,
        int insertAtStepOrder,
        UUID masterOperationId,
        List<DynamicParameterLimit> dynamicParams,
        String reason
) {
}
