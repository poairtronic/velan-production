package com.velan.production.execution.internal.domain.operationcontrol;

import java.util.List;
import java.util.UUID;

public record ResequenceCommand(
        UUID scProductId,
        List<UUID> orderedStepIds,
        String reason
) {
}
