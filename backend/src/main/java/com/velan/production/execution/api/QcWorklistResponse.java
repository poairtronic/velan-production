package com.velan.production.execution.api;

import io.swagger.v3.oas.annotations.media.Schema;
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
            @Schema(
                    description = "QC route for VENDOR operations: RM or MANUAL; null for IN_HOUSE and QC rows",
                    nullable = true,
                    allowableValues = {"RM", "MANUAL"})
            String qcRoute,
            String qcStartedByName,
            boolean qcStartedByInactive,
            UUID qcAssignedTo,
            String qcAssignedToName,
            Instant qcAssignedAt) {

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
                                Instant qcStartedAt,
                                String operationKind,
                                UUID vendorDcTrackerId,
                                String dcNumber,
                                String vendorName,
                                String qcRoute,
                                String qcStartedByName,
                                boolean qcStartedByInactive) {
                        this(pieceOperationId, pieceId, serialNumber, serialNo, pieceStatus, operationStatus,
                                        scId, scNumber, scCreatedAt, scProductId, productName, snapshotStepId,
                                        stepOrder,
                                        operationId, operationCode, operationName, sectionId, sectionCode, version,
                                        submittedAt, qcStartedBy, qcStartedAt, operationKind, vendorDcTrackerId,
                                        dcNumber, vendorName, qcRoute, qcStartedByName, qcStartedByInactive,
                                        null, null, null);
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
                                long version,
                                Instant submittedAt,
                                UUID qcStartedBy,
                                Instant qcStartedAt) {
                        this(pieceOperationId, pieceId, serialNumber, serialNo, pieceStatus, operationStatus,
                                        scId, scNumber, scCreatedAt, scProductId, productName, snapshotStepId,
                                        stepOrder,
                                        operationId, operationCode, operationName, sectionId, sectionCode, version,
                                        submittedAt, qcStartedBy, qcStartedAt, null, null, null, null, null, null,
                                        false);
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
                                        scId, scNumber, scCreatedAt, scProductId, productName, snapshotStepId,
                                        stepOrder,
                                        operationId, operationCode, operationName, sectionId, sectionCode, version,
                                        null, null, null);
                }
        }
}
