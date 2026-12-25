package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AttentionItemResponse(
        UUID exceptionId,
        UUID scId,
        String scNumber,
        UUID scProductId,
        String productName,
        UUID snapshotStepId,
        int stepOrder,
        UUID operationId,
        String operationName,
        UUID pieceId,
        String serialNumber,
        UUID pieceOperationId,
        int attemptNo,
        QcExceptionStatus status,
        PmDispositionType currentDisposition,
        String failDescription,
        UUID raisedBy,
        String raisedByName,
        Instant raisedAt,
        long version,
        List<FailedValueItem> values) {

    public record FailedValueItem(
            UUID stepParameterId,
            String parameterName,
            String kind,
            String dataType,
            String unit,
            BigDecimal minValue,
            BigDecimal maxValue,
            BigDecimal targetValue,
            String operatorValue,
            String qcValue,
            String operatorResult,
            String qcResult) {
    }
}
