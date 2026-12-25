package com.velan.production.order.api;

import com.velan.production.order.api.domain.DynamicValuesScopeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DynamicValuesPreviewResponse(
        UUID importBatchId,
        DynamicValuesScopeType scopeType,
        UUID scopeId,
        String fileName,
        Instant expiresAt,
        Summary summary,
        List<ProductPreview> products,
        List<RowError> errors) {

    public record Summary(
            int totalRows,
            int totalProducts,
            int validProducts,
            int failedProducts,
            int totalTargetBindings) {
    }

    public record TargetScProduct(
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            int quantity) {
    }

    public record PreviewValueRow(
            int rowNumber,
            String operationCode,
            String parameterCode,
            String parameterName,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal targetValue,
            String changeType) {
        public PreviewValueRow(
                int rowNumber,
                String operationCode,
                String parameterCode,
                String parameterName,
                BigDecimal minValue,
                BigDecimal maxValue,
                BigDecimal targetValue) {
            this(rowNumber, operationCode, parameterCode, parameterName, minValue, maxValue, targetValue, "ADDED");
        }
    }

    public record RowError(
            int rowNumber,
            String productCode,
            String column,
            String code,
            String message) {
    }

    public record ProductPreview(
            String productCode,
            String status,
            List<TargetScProduct> targets,
            List<PreviewValueRow> values,
            List<RowError> errors) {
    }
}
