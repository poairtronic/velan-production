package com.velan.production.order.api;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import java.time.Instant;
import java.util.UUID;

public record DynamicValuesImportSummaryResponse(
        UUID importBatchId,
        String source,
        DynamicValuesScopeType scopeType,
        UUID scopeId,
        String scopeLabel,
        String fileName,
        String fileSha256,
        int fileSizeBytes,
        boolean fileStored,
        String status,
        boolean previewExpired,
        int totalRows,
        int totalProducts,
        int succeededProducts,
        int failedProducts,
        Instant previewExpiresAt,
        ActorSummary uploadedBy,
        Instant createdAt,
        ActorSummary committedBy,
        Instant committedAt) {

    public record ActorSummary(
            UUID userId,
            String employeeId,
            String name) {
    }
}
