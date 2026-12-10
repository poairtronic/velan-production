package com.velan.production.quality.api;

import com.velan.production.quality.api.domain.PmDispositionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import java.time.Instant;
import java.util.UUID;

public record QcExceptionRecord(
        UUID id,
        UUID scId,
        UUID pieceId,
        UUID pieceOperationId,
        int attemptNo,
        String exceptionType,
        String reason,
        QcExceptionStatus status,
        String ecrStatus,
        String ecrReportNumber,
        Instant ecrSentAt,
        UUID raisedBy,
        Instant raisedAt,
        long version,
        PmDispositionType currentDisposition,
        UUID decidedBy,
        Instant decidedAt) {

    public QcExceptionRecord(
            UUID id,
            UUID scId,
            UUID pieceId,
            UUID pieceOperationId,
            int attemptNo,
            String exceptionType,
            String reason,
            QcExceptionStatus status,
            String ecrStatus,
            String ecrReportNumber,
            UUID raisedBy,
            Instant raisedAt,
            long version,
            PmDispositionType currentDisposition,
            UUID decidedBy,
            Instant decidedAt) {
        this(
                id, scId, pieceId, pieceOperationId, attemptNo, exceptionType, reason,
                status, ecrStatus, ecrReportNumber, null, raisedBy, raisedAt, version,
                currentDisposition, decidedBy, decidedAt);
    }
}
