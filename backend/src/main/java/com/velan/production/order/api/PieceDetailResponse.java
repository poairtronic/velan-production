package com.velan.production.order.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PieceDetailResponse(
        UUID pieceId,
        int serialNo,
        String serialNumber,
        String status,
        boolean isReplacement,
        long version,
        UUID scId,
        String scNumber,
        UUID scProductId,
        String productName,
        Instant createdAt,
        Instant updatedAt,
        List<PieceOperationDetail> operations) {

    public record PieceOperationDetail(
            UUID operationId,
            int stepOrder,
            String nodeType,
            String operationCode,
            String operationName,
            String operationKind,
            boolean isExtraProcess,
            boolean pieceScoped,
            String status,
            int attemptNo,
            Instant startedAt,
            Instant completedAt,
            UUID startedBy,
            UUID completedBy,
            long version) {

        public PieceOperationDetail(
                UUID operationId,
                int stepOrder,
                String nodeType,
                String operationCode,
                String operationName,
                String status,
                int attemptNo,
                Instant startedAt,
                Instant completedAt,
                UUID startedBy,
                UUID completedBy,
                long version) {
            this(operationId, stepOrder, nodeType, operationCode, operationName,
                    null, false, false, status, attemptNo, startedAt, completedAt,
                    startedBy, completedBy, version);
        }
    }
}
