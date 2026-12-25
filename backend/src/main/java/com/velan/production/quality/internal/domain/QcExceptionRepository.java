package com.velan.production.quality.internal.domain;

import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.QcExceptionRecord;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface QcExceptionRepository {

    int MAX_BATCH_PIECES = 150;

    record FailedPieceOpContext(
            UUID pieceOperationId,
            UUID pieceId,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            int attemptNo,
            boolean hasOpenException) {
    }

    record QuarantinedPieceItem(
            UUID exceptionId,
            UUID scId,
            String scNumber,
            UUID scProductId,
            UUID snapshotStepId,
            UUID pieceId,
            String serialNumber,
            UUID pieceOperationId,
            int attemptNo,
            QcExceptionStatus status,
            PmDispositionType currentDisposition,
            String reason,
            UUID raisedBy,
            Instant raisedAt,
            long version,
            String ecrStatus,
            String ecrReportNumber,
            Instant ecrSentAt) {

        public QuarantinedPieceItem(
                UUID exceptionId,
                UUID scId,
                String scNumber,
                UUID scProductId,
                UUID snapshotStepId,
                UUID pieceId,
                String serialNumber,
                UUID pieceOperationId,
                int attemptNo,
                QcExceptionStatus status,
                PmDispositionType currentDisposition,
                String reason,
                UUID raisedBy,
                Instant raisedAt,
                long version) {
            this(
                    exceptionId, scId, scNumber, scProductId, snapshotStepId, pieceId, serialNumber,
                    pieceOperationId, attemptNo, status, currentDisposition, reason, raisedBy, raisedAt, version,
                    null, null, null);
        }
    }

    List<FailedPieceOpContext> loadFailedPieceOpContexts(List<UUID> pieceOperationIds);

    List<UUID> createExceptionsForFailedPieceOperations(
            List<FailedPieceOpContext> contexts,
            String reason,
            UUID raisedBy,
            Instant raisedAt);

    default List<UUID> createExceptionsForFailedPieceOperationsWithReasons(
            List<FailedPieceOpContext> contexts,
            java.util.Map<UUID, String> reasonsByPieceOpId,
            String defaultReason,
            UUID raisedBy,
            Instant raisedAt) {
        return createExceptionsForFailedPieceOperations(contexts, defaultReason, raisedBy, raisedAt);
    }

    int insertAttentionItemsForExceptions(
            List<UUID> exceptionIds,
            List<FailedPieceOpContext> contexts,
            UUID raisedBy,
            Instant raisedAt);

    List<QuarantinedPieceItem> findQuarantinedForPm(
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            QcExceptionStatus status,
            int offset,
            int limit);

    Optional<QcExceptionRecord> lockExceptionForDecision(UUID exceptionId);

    int appendDispositionHistory(
            UUID dispositionId,
            UUID scId,
            UUID exceptionId,
            UUID pieceId,
            UUID pieceOperationId,
            PmDispositionType disposition,
            String reason,
            UUID decidedBy,
            Instant decidedAt);

    int recordDisposition(UUID exceptionId, long expectedVersion);

    int countDispositionHistory(UUID exceptionId);
}
