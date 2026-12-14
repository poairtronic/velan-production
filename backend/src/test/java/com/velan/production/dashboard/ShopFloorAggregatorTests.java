package com.velan.production.dashboard;

import com.velan.production.dashboard.ShopFloorAggregator.ActivePieceOpRow;
import com.velan.production.dashboard.ShopFloorAggregator.VendorStepKey;
import com.velan.production.dashboard.ShopFloorDtos.ShopFloorResponse;
import com.velan.production.dashboard.ShopFloorDtos.TurnaroundSummary;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShopFloorAggregatorTests {

    private final ShopFloorAggregator aggregator = new ShopFloorAggregator();

    @Test
    void emptyDataReturnsZeroTotals() {
        ShopFloorResponse res = aggregator.aggregate(
                List.of(), Map.of(), List.of(), List.of(), new TurnaroundSummary(0, null), false, null);
        assertEquals(0, res.totalActivePieces());
        assertEquals(0, res.notStartedCount());
        assertTrue(res.pieceHoldCounts().isEmpty());
        assertTrue(res.operationBuckets().isEmpty());
    }

    @Test
    void enforcesQ39_13PrecedenceAndTotalsMatchActivePieces() {
        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();
        UUID step1 = UUID.randomUUID();
        UUID step2 = UUID.randomUUID();
        UUID prod = UUID.randomUUID();

        // Piece 1: AWAITING_MATERIAL (wins over op)
        UUID p1 = UUID.randomUUID();
        // Piece 2: IN_PRODUCTION, op1 PASSED, op2 OPENED (b wins)
        UUID p2 = UUID.randomUUID();
        // Piece 3: IN_PRODUCTION, op1 WAITING, op2 PENDING (c: lowest step_order = op1)
        UUID p3 = UUID.randomUUID();
        // Piece 4: CREATED, no ops (d: NOT_STARTED)
        UUID p4 = UUID.randomUUID();

        List<ActivePieceOpRow> rows = List.of(
                new ActivePieceOpRow(p1, "AWAITING_MATERIAL", prod, step1, 1, op1, "OP1", "Turn", "IN_HOUSE", "WAITING", null),
                new ActivePieceOpRow(p2, "IN_PRODUCTION", prod, step1, 1, op1, "OP1", "Turn", "IN_HOUSE", "PASSED", null),
                new ActivePieceOpRow(p2, "IN_PRODUCTION", prod, step2, 2, op2, "OP2", "Mill", "IN_HOUSE", "OPENED", null),
                new ActivePieceOpRow(p3, "IN_PRODUCTION", prod, step1, 1, op1, "OP1", "Turn", "IN_HOUSE", "WAITING", null),
                new ActivePieceOpRow(p3, "IN_PRODUCTION", prod, step2, 2, op2, "OP2", "Mill", "IN_HOUSE", "PENDING", null),
                new ActivePieceOpRow(p4, "CREATED", prod, null, null, null, null, null, null, null, null)
        );

        ShopFloorResponse res = aggregator.aggregate(
                rows, Map.of(), List.of(), List.of(), new TurnaroundSummary(0, null), false, null);

        assertEquals(4, res.totalActivePieces());
        assertEquals(1L, res.pieceHoldCounts().get("AWAITING_MATERIAL"));
        assertEquals(1L, res.notStartedCount());
        assertEquals(2, res.operationBuckets().size());
    }

    @Test
    void vendorSplitAndCapacityConflictFlag() {
        UUID opV = UUID.randomUUID();
        UUID stepV = UUID.randomUUID();
        UUID prod = UUID.randomUUID();

        List<ActivePieceOpRow> rows = List.of(
                new ActivePieceOpRow(UUID.randomUUID(), "IN_PRODUCTION", prod, stepV, 1, opV, "V1", "Heat", "VENDOR", "WAITING", null),
                new ActivePieceOpRow(UUID.randomUUID(), "IN_PRODUCTION", prod, stepV, 1, opV, "V1", "Heat", "VENDOR", "WAITING", null)
        );

        // 3 untagged open DC qty > 2 pieces at step -> atVendor=2, awaitingDc=0, conflict=true
        Map<VendorStepKey, Long> dcQty = Map.of(new VendorStepKey(prod, stepV), 3L);
        ShopFloorResponse res = aggregator.aggregate(
                rows, dcQty, List.of(), List.of(), new TurnaroundSummary(0, null), false, null);

        assertEquals(1, res.operationBuckets().size());
        var bucket = res.operationBuckets().getFirst();
        assertEquals(2L, bucket.atVendorCount());
        assertEquals(0L, bucket.awaitingDcCount());
        assertTrue(bucket.capacityConflict());

        // 1 untagged open DC qty < 2 pieces -> atVendor=1, awaitingDc=1, conflict=false
        ShopFloorResponse res2 = aggregator.aggregate(
                rows, Map.of(new VendorStepKey(prod, stepV), 1L), List.of(), List.of(), new TurnaroundSummary(0, null), false, null);
        var b2 = res2.operationBuckets().getFirst();
        assertEquals(1L, b2.atVendorCount());
        assertEquals(1L, b2.awaitingDcCount());
        assertFalse(b2.capacityConflict());
    }
}
