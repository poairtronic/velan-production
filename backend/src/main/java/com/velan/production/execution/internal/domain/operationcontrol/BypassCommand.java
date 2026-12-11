package com.velan.production.execution.internal.domain.operationcontrol;

import java.util.List;
import java.util.UUID;

public record BypassCommand(
        List<UUID> pieceOperationIds,
        UUID scProductId,
        UUID snapshotStepId,
        String reason
) {
}
