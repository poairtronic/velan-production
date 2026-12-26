package com.velan.production.quality.api;

import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.shared.tolerance.domain.ToleranceFlag;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record QcGridResponse(
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID operationId,
        UUID sectionId,
        String operationKind,
        List<ToleranceParameterResponse> parameters,
        List<GridRow> rows) {

    public record GridRow(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            String status,
            Instant qcStartedAt,
            UUID qcStartedBy,
            long version,
            List<GridCell> cells,
            UUID dcId,
            String dcNumber,
            String vendorName,
            UUID qcAssignedTo,
            String qcAssignedToName,
            Instant qcDecidedAt,
            UUID qcDecidedBy,
            String qcRemark,
            boolean vendorRouted,
            String verificationMode,
            String vendorVerdictStatus,
            String vendorVerdict,
            boolean differsFromRm) {

        public GridRow(
                UUID pieceOperationId,
                UUID pieceId,
                String serialNumber,
                String status,
                Instant qcStartedAt,
                UUID qcStartedBy,
                long version,
                List<GridCell> cells,
                UUID dcId,
                String dcNumber,
                String vendorName,
                UUID qcAssignedTo,
                String qcAssignedToName,
                Instant qcDecidedAt,
                UUID qcDecidedBy,
                String qcRemark) {
            this(pieceOperationId, pieceId, serialNumber, status, qcStartedAt, qcStartedBy, version, cells,
                    dcId, dcNumber, vendorName, qcAssignedTo, qcAssignedToName, qcDecidedAt, qcDecidedBy, qcRemark,
                    false, null, null, null, false);
        }

        public GridRow(
                UUID pieceOperationId,
                UUID pieceId,
                String serialNumber,
                String status,
                Instant qcStartedAt,
                UUID qcStartedBy,
                long version,
                List<GridCell> cells,
                UUID dcId,
                String dcNumber,
                String vendorName) {
            this(pieceOperationId, pieceId, serialNumber, status, qcStartedAt, qcStartedBy, version, cells,
                    dcId, dcNumber, vendorName, null, null, null, null, null);
        }

        public GridRow(
                UUID pieceOperationId,
                UUID pieceId,
                String serialNumber,
                String status,
                Instant qcStartedAt,
                UUID qcStartedBy,
                long version,
                List<GridCell> cells) {
            this(pieceOperationId, pieceId, serialNumber, status, qcStartedAt, qcStartedBy, version, cells,
                    null, null, null);
        }
    }

    public record GridCell(
            UUID stepParameterId,
            OperatorCellValue operatorValue,
            QcCellValue qcValue) {
    }

    public record OperatorCellValue(
            BigDecimal valNumeric,
            Boolean valBool,
            String valText,
            String valOptionCode,
            String valOptionLabel,
            UUID valFileId,
            String result,
            ToleranceFlag toleranceFlag,
            Instant submittedAt,
            UUID submittedBy) {
    }

    public record QcCellValue(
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
