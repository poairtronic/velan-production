package com.velan.production.engineering.api;

import java.time.Instant;
import java.util.UUID;

public record DrawingResponse(
        UUID drawingId,
        String kind,
        UUID scProductId,
        String fileName,
        String contentType,
        long sizeBytes,
        int versionNo,
        boolean isCurrent,
        UUID uploadedBy,
        Instant uploadedAt,
        Instant supersededAt) {
}
