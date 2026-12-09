package com.velan.production.execution.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record QcWorklistResponse(
        LocalDate date,
        int page,
        int size,
        long totalElements,
        int totalPages,
        List<QcWorklistItem> items) {

    public record QcWorklistItem(
            UUID pieceOperationId,
            UUID pieceId,
            String serialNumber,
            int serialNo,
            String pieceStatus,
            String operationStatus,
            UUID scId,
            String scNumber,
            Instant scCreatedAt,
            UUID scProductId,
            String productName,
            UUID snapshotStepId,
            int stepOrder,
            UUID operationId,
            String operationCode,
            String operationName,
            UUID sectionId,
            String sectionCode,
            long version,
            Instant submittedAt,
            UUID qcStartedBy,
            Instant qcStartedAt,
            String operationKind,
            UUID vendorDcTrackerId,
            String dcNumber,
            String vendorName,
            String qcRoute,
            String qcStartedByName,
            boolean qcStartedByInactive) {

        public QcWorklistItem(
                UUID pieceOperationId,
                UUID pieceId,
                String serialNumber,
                int serialNo,
                String pieceStatus,
                String operationStatus,
                UUID scId,
                String scNumber,
                Instant scCreatedAt,
                UUID scProductId,
                String productName,
                UUID snapshotStepId,
                int stepOrder,
                UUID operationId,
                String operationCode,
                String operationName,
                UUID sectionId,
                String sectionCode,
                long version,
                Instant submittedAt,
                UUID qcStartedBy,
                Instant qcStartedAt) {
            this(pieceOperationId, pieceId, serialNumber, serialNo, pieceStatus, operationStatus,
                    scId, scNumber, scCreatedAt, scProductId, productName, snapshotStepId, stepOrder,
                    operationId, operationCode, operationName, sectionId, sectionCode, version,
                    submittedAt, qcStartedBy, qcStartedAt, null, null, null, null, null, null, false);
        }

        public QcWorklistItem(
                UUID pieceOperationId,
                UUID pieceId,
                String serialNumber,
                int serialNo,
                String pieceStatus,
                String operationStatus,
                UUID scId,
                String scNumber,
                Instant scCreatedAt,
                UUID scProductId,
                String productName,
                UUID snapshotStepId,
                int stepOrder,
                UUID operationId,
                String operationCode,
                String operationName,
                UUID sectionId,
                String sectionCode,
                long version) {
            this(pieceOperationId, pieceId, serialNumber, serialNo, pieceStatus, operationStatus,
                    scId, scNumber, scCreatedAt, scProductId, productName, snapshotStepId, stepOrder,
                    operationId, operationCode, operationName, sectionId, sectionCode, version,
                    null, null, null);
        }
    }
}
