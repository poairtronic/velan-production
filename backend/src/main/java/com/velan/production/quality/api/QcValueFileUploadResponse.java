package com.velan.production.quality.api;

import java.util.UUID;

public record QcValueFileUploadResponse(
        UUID pieceOperationId,
        UUID stepParameterId,
        UUID fileId,
        String fileName,
        String contentType,
        long sizeBytes,
        String result,
        long version) {
}
