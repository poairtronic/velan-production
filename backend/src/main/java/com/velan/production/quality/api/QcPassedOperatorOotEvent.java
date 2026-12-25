package com.velan.production.quality.api;

import java.util.UUID;

public record QcPassedOperatorOotEvent(
        UUID scId,
        UUID scProductId,
        UUID pieceId,
        UUID pieceOperationId,
        UUID snapshotStepId,
        String serialNumber,
        int outOfToleranceCount
) {
}
