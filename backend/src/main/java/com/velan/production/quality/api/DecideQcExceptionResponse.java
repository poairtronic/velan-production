package com.velan.production.quality.api;

import java.time.Instant;
import java.util.UUID;

public record DecideQcExceptionResponse(
        UUID exceptionId,
        UUID scId,
        UUID pieceId,
        UUID pieceOperationId,
        QcExceptionStatus status,
        PmDispositionType disposition,
        String reason,
        UUID decidedBy,
        Instant decidedAt,
        long version,
        int historyCount) {
}
