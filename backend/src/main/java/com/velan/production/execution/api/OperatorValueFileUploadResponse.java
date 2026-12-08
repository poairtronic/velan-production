package com.velan.production.execution.api;

import java.util.UUID;

public record OperatorValueFileUploadResponse(
        UUID pieceOperationId,
        UUID stepParameterId,
        UUID fileId,
        String fileName,
        String contentType,
        long sizeBytes,
        String result,
        long version) {
}
