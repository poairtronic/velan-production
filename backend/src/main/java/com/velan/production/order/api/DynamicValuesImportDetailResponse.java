package com.velan.production.order.api;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DynamicValuesImportDetailResponse(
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
        Instant previewExpiresAt,
        DynamicValuesImportSummaryResponse.ActorSummary uploadedBy,
        Instant createdAt,
        DynamicValuesImportSummaryResponse.ActorSummary committedBy,
        Instant committedAt,
        Summary summary,
        List<ProductResult> products,
        List<DynamicValuesPreviewResponse.RowError> errors,
        List<LinkedImportRecord> importRecords) {

    public record Summary(
            int totalRows,
            int totalProducts,
            int validOrSucceededProducts,
            int failedProducts,
            int bindingsCount,
            int completedDesignNodes) {
    }

    public record ProductResult(
            String productCode,
            String status,
            List<DynamicValuesPreviewResponse.TargetScProduct> targets,
            int valuesOrCommittedCount,
            Boolean designNodeCompleted,
            List<DynamicValuesPreviewResponse.PreviewValueRow> previewValues,
            List<DynamicValuesPreviewResponse.RowError> errors) {
    }

    public record LinkedImportRecord(
            UUID importRecordId,
            UUID scId,
            String scNumber,
            String source,
            Instant importedAt) {
    }
}
