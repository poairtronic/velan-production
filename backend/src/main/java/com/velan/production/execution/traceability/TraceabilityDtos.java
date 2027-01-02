package com.velan.production.execution.traceability;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Immutable DTOs for the read-only Piece Traceability module.
 */
public final class TraceabilityDtos {

    private TraceabilityDtos() {
    }

    public record ScTraceSummaryPage(
            List<ScTraceSummary> items,
            int page,
            int size,
            long totalElements,
            int totalPages) {
    }

    public record ScTraceSummary(
            UUID id,
            String scNumber,
            String poNumber,
            String status,
            String source,
            int productCount,
            int pieceCount,
            int completedPieces,
            int failedOrHoldPieces,
            int issuePieces,
            Instant createdAt) {
    }

    public record ScTraceDetail(
            ScTraceSummary sc,
            List<ProductTraceSummary> products) {
    }

    public record ProductTraceSummary(
            UUID scProductId,
            UUID productId,
            String productName,
            int quantity,
            int pieceCount,
            int stepCount,
            int completedPieces,
            int inProgressPieces,
            int failedOrHoldPieces,
            int scrappedPieces,
            int replacementPieces,
            int issueCount) {
    }

    public record PieceTraceSummary(
            UUID pieceId,
            String serialNumber,
            String displayLabel,
            String status,
            String stageStatus,
            String stageLabel,
            boolean isReplacement,
            String currentStepName,
            String currentOpStatus,
            int completedSteps,
            int totalSteps,
            boolean hasFail,
            boolean hasOot,
            boolean hasException,
            boolean hasRework,
            boolean hasExtraOrAdhoc,
            boolean hasDynamicSpecs,
            boolean hasQcValues,
            Instant lastActivityAt) {

        public PieceTraceSummary(
                UUID pieceId,
                String serialNumber,
                String displayLabel,
                String status,
                boolean isReplacement,
                String currentStepName,
                String currentOpStatus,
                int completedSteps,
                int totalSteps,
                boolean hasFail,
                boolean hasOot,
                boolean hasException,
                boolean hasRework,
                boolean hasExtraOrAdhoc,
                boolean hasDynamicSpecs,
                boolean hasQcValues,
                Instant lastActivityAt) {
            this(pieceId, serialNumber, displayLabel, status, null, null, isReplacement,
                    currentStepName, currentOpStatus, completedSteps, totalSteps,
                    hasFail, hasOot, hasException, hasRework, hasExtraOrAdhoc,
                    hasDynamicSpecs, hasQcValues, lastActivityAt);
        }

        public boolean hasAnyIssue() {
            return hasFail || hasOot || hasException || hasRework || hasExtraOrAdhoc;
        }
    }

    public record ReplacementLink(
            UUID pieceId,
            String serialNumber,
            String status,
            int lineageDepth) {
    }

    public record PieceTraceDetail(
            UUID scId,
            String scNumber,
            String poNumber,
            String scStatus,
            String scSource,
            UUID scProductId,
            UUID productId,
            String productName,
            int productQuantity,
            UUID pieceId,
            String serialNumber,
            String displayLabel,
            String pieceStatus,
            boolean isReplacement,
            ReplacementLink originalPiece,
            List<ReplacementLink> replacementPieces,
            boolean hasFail,
            boolean hasOot,
            boolean hasException,
            boolean hasRework,
            boolean hasExtraOrAdhoc,
            int completedSteps,
            int totalSteps,
            List<StepTraceItem> steps,
            List<PieceEventTraceItem> events) {
    }

    public record StepTraceItem(
            UUID snapshotStepId,
            int stepOrder,
            String nodeType,
            String operationName,
            String operationCode,
            String operationKind,
            boolean isExtraProcess,
            boolean isPieceScopedAdhoc,
            boolean isUpcoming,
            UUID pieceOperationId,
            int attemptNo,
            String status,
            String routeType,
            String operatorName,
            String machineName,
            Instant startedAt,
            Instant completedAt,
            String qcInspectorName,
            String qcDecision,
            String qcNotes,
            Instant qcInspectedAt,
            String vendorName,
            String vendorDcNumber,
            String vendorDcStatus,
            String vendorVerdict,
            String vendorApplyStatus,
            boolean vendorDiffersFromRm,
            String vendorRemark,
            List<ParameterTraceRow> parameters,
            List<QcExceptionTraceItem> exceptions,
            List<VendorReworkTraceItem> reworkCycles) {

        public boolean hasIssue() {
            boolean failedStatus = "FAILED".equalsIgnoreCase(status)
                    || "SUPERSEDED".equalsIgnoreCase(status)
                    || "CONCESSION_ACCEPTED".equalsIgnoreCase(status)
                    || "BYPASSED".equalsIgnoreCase(status);
            boolean paramIssue = parameters.stream().anyMatch(p -> p.hasIssue());
            boolean excIssue = !exceptions.isEmpty();
            boolean reworkIssue = !reworkCycles.isEmpty();
            boolean vendorIssue = "FAIL".equalsIgnoreCase(vendorVerdict) || vendorDiffersFromRm;
            return failedStatus || isExtraProcess || isPieceScopedAdhoc || paramIssue || excIssue || reworkIssue || vendorIssue;
        }
    }

    public record ParameterTraceRow(
            UUID stepParameterId,
            int paramOrder,
            String code,
            String name,
            String description,
            String kind,
            String dataType,
            String unit,
            boolean hasDynamicSpec,
            BigDecimal targetValue,
            BigDecimal minValue,
            BigDecimal maxValue,
            String expectedDisplay,
            String operatorStatus,
            String operatorValue,
            String operatorResult,
            UUID operatorFileId,
            String operatorFileName,
            String operatorSubmittedBy,
            Instant operatorSubmittedAt,
            boolean operatorOot,
            String qcStatus,
            String qcValue,
            String qcResult,
            UUID qcFileId,
            String qcFileName,
            String qcRecordedBy,
            Instant qcRecordedAt) {

        public boolean hasIssue() {
            return operatorOot
                    || "FAIL".equalsIgnoreCase(operatorResult)
                    || "FAIL".equalsIgnoreCase(qcResult);
        }
    }

    public record PmDispositionTraceItem(
            UUID id,
            String disposition,
            String reason,
            String decidedBy,
            Instant decidedAt) {
    }

    public record QcExceptionTraceItem(
            UUID id,
            String exceptionType,
            String reason,
            String status,
            int attemptNo,
            String ecrStatus,
            String ecrReference,
            UUID replacementPieceId,
            String replacementPieceSerial,
            String raisedBy,
            Instant raisedAt,
            List<PmDispositionTraceItem> dispositions) {
    }

    public record VendorReworkTraceItem(
            UUID id,
            int cycleNo,
            String origin,
            String qcMode,
            String status,
            String vendorName,
            String dcNumber,
            int quantity,
            String remarks,
            String pieceVerdict,
            String pieceRemark,
            String decidedBy,
            Instant dispatchedAt,
            Instant decidedAt,
            Instant createdAt) {
    }

    public record PieceEventTraceItem(
            UUID id,
            UUID pieceOperationId,
            String eventType,
            String fromStatus,
            String toStatus,
            String actorName,
            Instant occurredAt,
            String note) {
    }

    public record ExportBundle(
            String title,
            String subtitle,
            String fileBaseName,
            List<PieceTraceDetail> pieces) {
    }
}
