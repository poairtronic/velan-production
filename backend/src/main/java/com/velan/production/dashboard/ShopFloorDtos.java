package com.velan.production.dashboard;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * DTOs for Phase 39.3 Shop Floor Status endpoint.
 */
public final class ShopFloorDtos {

    private ShopFloorDtos() {
    }

    public record ShopFloorResponse(
            long totalActivePieces,
            Map<String, Long> pieceHoldCounts,
            long notStartedCount,
            List<OperationBucketRow> operationBuckets,
            List<MachineLoadRow> machineLoads,
            List<OperatorLoadRow> operatorLoads,
            TurnaroundSummary turnaround) {
    }

    public record OperationBucketRow(
            UUID operationId,
            String operationCode,
            String operationName,
            Map<String, Long> statusCounts,
            long atVendorCount,
            long awaitingDcCount,
            boolean capacityConflict) {
    }

    public record MachineLoadRow(
            UUID machineId,
            String machineCode,
            String machineName,
            long pendingCount,
            long openedCount,
            long totalLoad) {
    }

    public record OperatorLoadRow(
            UUID operatorId,
            String operatorName,
            long pendingCount,
            long openedCount,
            long totalLoad) {
    }

    public record TurnaroundSummary(
            long sampleCount,
            Double averageMinutes) {
    }
}
