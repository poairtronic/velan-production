package com.velan.production.execution.api;

import com.velan.production.execution.internal.domain.ToleranceFlag;
import com.velan.production.order.api.ToleranceParameterResponse;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OperatorGridResponse(
        UUID entryId,
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID operationId,
        String scNumber,
        String poNumber,
        String productName,
        String operationName,
        Integer entryQuantity,
        List<ToleranceParameterResponse> parameters,
        List<GridRow> rows) {

    public record GridRow(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            String status,
            UUID machineId,
            Instant startedAt,
            UUID startedBy,
            long version,
            List<GridCell> cells) {
    }

    public record GridCell(
            UUID stepParameterId,
            String status,
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            String valOptionLabel,
            UUID valFileId,
            String result,
            ToleranceFlag toleranceFlag,
            Instant updatedAt,
            UUID updatedBy) {
    }
}
