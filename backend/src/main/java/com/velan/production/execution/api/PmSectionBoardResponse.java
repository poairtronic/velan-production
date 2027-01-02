package com.velan.production.execution.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record PmSectionBoardResponse(
        LocalDate date,
        UUID sectionId,
        List<BoardStepSummary> items) {

    public record BoardStepSummary(
            UUID sectionId,
            String sectionCode,
            String sectionName,
            UUID scId,
            String scNumber,
            UUID scProductId,
            String productName,
            UUID snapshotStepId,
            int stepOrder,
            UUID operationId,
            String operationCode,
            String operationName,
            long activeEntryCount,
            long operatorCount,
            long readyPieceCount,
            long openedPieceCount,
            long qcPendingPieceCount,
            long qcInProgressPieceCount,
            long unassignedReadyPieceCount,
            long assigneeInactiveCount,
            long unreleasedCount) {
        public BoardStepSummary(
                UUID sectionId,
                String sectionCode,
                String sectionName,
                UUID scId,
                String scNumber,
                UUID scProductId,
                String productName,
                UUID snapshotStepId,
                int stepOrder,
                UUID operationId,
                String operationCode,
                String operationName,
                long activeEntryCount,
                long operatorCount,
                long readyPieceCount,
                long openedPieceCount,
                long qcPendingPieceCount,
                long qcInProgressPieceCount,
                long unassignedReadyPieceCount,
                long assigneeInactiveCount) {
            this(
                    sectionId, sectionCode, sectionName, scId, scNumber, scProductId,
                    productName, snapshotStepId, stepOrder, operationId, operationCode,
                    operationName, activeEntryCount, operatorCount, readyPieceCount,
                    openedPieceCount, qcPendingPieceCount, qcInProgressPieceCount,
                    unassignedReadyPieceCount, assigneeInactiveCount, 0L);
        }
    }
}
