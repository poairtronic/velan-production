package com.velan.production.dashboard;

import com.velan.production.dashboard.ShopFloorDtos.MachineLoadRow;
import com.velan.production.dashboard.ShopFloorDtos.OperationBucketRow;
import com.velan.production.dashboard.ShopFloorDtos.OperatorLoadRow;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.ShopFloorDtos.TurnaroundSummary;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Pure aggregation engine for Phase 39.3 Shop Floor Status (Q39-9, Q39-13, Q39-14, Q39-15).
 */
@Component
public class ShopFloorAggregator {

    private static final Set<String> HOLD_PIECE_STATUSES = Set.of(
            "AWAITING_MATERIAL", "AWAITING_REPLACEMENT_RELEASE", "ON_HOLD_QC_FAILED");

    private static final Set<String> IN_FLIGHT_OP_STATUSES = Set.of(
            "OPENED", "QC_PENDING", "QC_IN_PROGRESS");

    private static final Set<String> RESOLVED_OP_STATUSES = Set.of(
            "PASSED", "CONCESSION_ACCEPTED", "BYPASSED", "SUPERSEDED", "RESOLVED_BY_EXTRA", "RESOLVED_BY_RETURN", "CANCELLED");

    private static final Set<String> QC_ONLY_OP_STATUSES = Set.of("QC_PENDING", "QC_IN_PROGRESS");

    public record ActivePieceOpRow(
            UUID pieceId,
            String pieceStatus,
            UUID scProductId,
            UUID snapshotStepId,
            Integer stepOrder,
            UUID operationId,
            String operationCode,
            String operationName,
            String effectiveRoute,
            String opStatus,
            UUID scheduledOperatorId) {
    }

    public record VendorStepKey(UUID scProductId, UUID snapshotStepId) {
    }

    public ShopFloorResponse aggregate(
            List<ActivePieceOpRow> rows,
            Map<VendorStepKey, Long> untaggedOpenDcQtyByStep,
            List<MachineLoadRow> machineLoads,
            List<OperatorLoadRow> operatorLoads,
            TurnaroundSummary turnaround,
            boolean qcOnly,
            UUID operatorOnlyUserId) {

        Map<UUID, List<ActivePieceOpRow>> byPiece = new LinkedHashMap<>();
        for (ActivePieceOpRow row : rows) {
            byPiece.computeIfAbsent(row.pieceId(), k -> new ArrayList<>()).add(row);
        }

        Map<String, Long> pieceHoldCounts = new LinkedHashMap<>();
        long notStartedCount = 0;
        long totalActivePieces = 0;

        Map<UUID, OperationAccumulator> opAccMap = new LinkedHashMap<>();
        Map<VendorStepKey, Long> vendorPiecesByStep = new LinkedHashMap<>();
        Map<VendorStepKey, UUID> vendorStepToOpId = new LinkedHashMap<>();

        for (List<ActivePieceOpRow> pieceRows : byPiece.values()) {
            ActivePieceOpRow first = pieceRows.getFirst();
            String pStatus = first.pieceStatus();

            // Q39-13 (a): piece-level hold statuses
            if (HOLD_PIECE_STATUSES.contains(pStatus)) {
                if (!qcOnly && operatorOnlyUserId == null) {
                    pieceHoldCounts.merge(pStatus, 1L, (a, b) -> a + b);
                    totalActivePieces++;
                }
                continue;
            }

            // Q39-13 (b): operation in OPENED, QC_PENDING, QC_IN_PROGRESS
            ActivePieceOpRow chosen = pieceRows.stream()
                    .filter(r -> r.opStatus() != null && IN_FLIGHT_OP_STATUSES.contains(r.opStatus()))
                    .min(Comparator.comparingInt(r -> r.stepOrder() == null ? Integer.MAX_VALUE : r.stepOrder()))
                    .orElse(null);

            // Q39-13 (c): lowest step_order unresolved operation
            if (chosen == null) {
                chosen = pieceRows.stream()
                        .filter(r -> r.opStatus() != null && !RESOLVED_OP_STATUSES.contains(r.opStatus()))
                        .min(Comparator.comparingInt(r -> r.stepOrder() == null ? Integer.MAX_VALUE : r.stepOrder()))
                        .orElse(null);
            }

            // Q39-13 (d): no operations yet -> NOT_STARTED
            if (chosen == null || chosen.operationId() == null) {
                if (!qcOnly && operatorOnlyUserId == null) {
                    notStartedCount++;
                    totalActivePieces++;
                }
                continue;
            }

            if (qcOnly && !QC_ONLY_OP_STATUSES.contains(chosen.opStatus())) {
                continue;
            }
            if (operatorOnlyUserId != null) {
                if (!operatorOnlyUserId.equals(chosen.scheduledOperatorId())
                        || !("PENDING".equals(chosen.opStatus()) || "OPENED".equals(chosen.opStatus()))) {
                    continue;
                }
            }

            totalActivePieces++;
            final ActivePieceOpRow selectedOp = chosen;
            OperationAccumulator acc = opAccMap.computeIfAbsent(
                    selectedOp.operationId(),
                    id -> new OperationAccumulator(id, selectedOp.operationCode(), selectedOp.operationName()));

            if ("VENDOR".equals(chosen.effectiveRoute()) && !qcOnly && operatorOnlyUserId == null) {
                VendorStepKey key = new VendorStepKey(chosen.scProductId(), chosen.snapshotStepId());
                vendorPiecesByStep.merge(key, 1L, (a, b) -> a + b);
                vendorStepToOpId.put(key, chosen.operationId());
            } else {
                acc.statusCounts.merge(chosen.opStatus(), 1L, (a, b) -> a + b);
            }
        }

        // Q39-14: Vendor-route split & capacity conflict flag
        if (!qcOnly && operatorOnlyUserId == null) {
            for (Map.Entry<VendorStepKey, Long> entry : vendorPiecesByStep.entrySet()) {
                VendorStepKey key = entry.getKey();
                long piecesAtStep = entry.getValue();
                long dcQty = untaggedOpenDcQtyByStep.getOrDefault(key, 0L);
                long atVendor = Math.min(dcQty, piecesAtStep);
                long awaitingDc = piecesAtStep - atVendor;
                boolean conflict = dcQty > piecesAtStep;

                OperationAccumulator acc = opAccMap.get(vendorStepToOpId.get(key));
                if (acc != null) {
                    acc.atVendorCount += atVendor;
                    acc.awaitingDcCount += awaitingDc;
                    if (conflict) {
                        acc.capacityConflict = true;
                    }
                }
            }
        }

        List<OperationBucketRow> buckets = opAccMap.values().stream()
                .map(a -> new OperationBucketRow(
                        a.operationId, a.operationCode, a.operationName,
                        Map.copyOf(a.statusCounts), a.atVendorCount, a.awaitingDcCount, a.capacityConflict))
                .toList();

        return new ShopFloorResponse(
                totalActivePieces,
                Map.copyOf(pieceHoldCounts),
                notStartedCount,
                buckets,
                qcOnly ? List.of() : machineLoads,
                qcOnly ? List.of() : operatorLoads,
                qcOnly ? new TurnaroundSummary(0, null) : turnaround);
    }

    private static final class OperationAccumulator {
        final UUID operationId;
        final String operationCode;
        final String operationName;
        final Map<String, Long> statusCounts = new LinkedHashMap<>();
        long atVendorCount;
        long awaitingDcCount;
        boolean capacityConflict;

        OperationAccumulator(UUID operationId, String operationCode, String operationName) {
            this.operationId = operationId;
            this.operationCode = operationCode;
            this.operationName = operationName;
        }
    }
}
