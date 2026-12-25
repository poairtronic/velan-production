package com.velan.production.execution.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record QcWorklistSummaryResponse(
        LocalDate date,
        List<QcSummaryItem> items) {

    public record QcSummaryItem(
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            UUID snapshotStepId,
            int stepOrder,
            UUID operationId,
            String operationCode,
            String operationName,
            UUID sectionId,
            String sectionCode,
            long qcPendingCount,
            long qcInProgressCount,
            long claimedByMeCount,
            String operationKind,
            long inactiveClaimCount,
            long assignedToMeCount,
            long assignedPieceCount,
            UUID assignedUserId,
            String assignedUserName) {

        public QcSummaryItem(
                UUID scId,
                String scNumber,
                UUID scProductId,
                String productName,
                UUID snapshotStepId,
                int stepOrder,
                UUID operationId,
                String operationCode,
                String operationName,
                UUID sectionId,
                String sectionCode,
                long qcPendingCount,
                long qcInProgressCount,
                long claimedByMeCount,
                String operationKind,
                long inactiveClaimCount) {
            this(scId, scNumber, scProductId, productName, snapshotStepId, stepOrder, operationId,
                    operationCode, operationName, sectionId, sectionCode, qcPendingCount, qcInProgressCount,
                    claimedByMeCount, operationKind, inactiveClaimCount, 0L, 0L, null, null);
        }

        public QcSummaryItem(
                UUID scId,
                String scNumber,
                UUID scProductId,
                String productName,
                UUID snapshotStepId,
                int stepOrder,
                UUID operationId,
                String operationCode,
                String operationName,
                UUID sectionId,
                String sectionCode,
                long qcPendingCount,
                long qcInProgressCount,
                long claimedByMeCount) {
            this(scId, scNumber, scProductId, productName, snapshotStepId, stepOrder, operationId,
                    operationCode, operationName, sectionId, sectionCode, qcPendingCount, qcInProgressCount,
                    claimedByMeCount, null, 0L);
        }
    }
}
