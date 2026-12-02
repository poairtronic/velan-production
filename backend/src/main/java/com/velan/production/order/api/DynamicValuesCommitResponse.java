package com.velan.production.order.api;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DynamicValuesCommitResponse(
        UUID importBatchId,
        DynamicValuesScopeType scopeType,
        UUID scopeId,
        String status,
        Summary summary,
        List<ProductCommitResult> products,
        Instant committedAt) {

    public record Summary(
            int totalRows,
            int totalProducts,
            int succeededProducts,
            int failedProducts,
            int committedBindings,
            int completedDesignNodes) {
    }

    public record ProductCommitResult(
            String productCode,
            String status,
            List<DynamicValuesPreviewResponse.TargetScProduct> targets,
            int committedValuesCount,
            boolean designNodeCompleted,
            List<DynamicValuesPreviewResponse.RowError> errors) {
    }
}
