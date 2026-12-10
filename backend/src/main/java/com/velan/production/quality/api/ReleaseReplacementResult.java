package com.velan.production.quality.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Result of releasing a single replacement piece from {@code AWAITING_REPLACEMENT_RELEASE}
 * to {@code IN_PRODUCTION}.
 */
public record ReleaseReplacementResult(
        UUID pieceId,
        UUID scId,
        String serialNumber,
        UUID readiedPieceOperationId,
        String readiedOperationName,
        UUID releasedBy,
        Instant releasedAt,
        long version) {

    public ReleaseReplacementResult(
            UUID pieceId,
            UUID scId,
            String serialNumber,
            UUID readiedPieceOperationId,
            UUID releasedBy,
            Instant releasedAt,
            long version) {
        this(pieceId, scId, serialNumber, readiedPieceOperationId, null, releasedBy, releasedAt, version);
    }

    public ReleaseReplacementResult {
        Objects.requireNonNull(pieceId, "pieceId must not be null");
        Objects.requireNonNull(scId, "scId must not be null");
        Objects.requireNonNull(serialNumber, "serialNumber must not be null");
        Objects.requireNonNull(readiedPieceOperationId, "readiedPieceOperationId must not be null");
        Objects.requireNonNull(releasedBy, "releasedBy must not be null");
        Objects.requireNonNull(releasedAt, "releasedAt must not be null");
    }
}
