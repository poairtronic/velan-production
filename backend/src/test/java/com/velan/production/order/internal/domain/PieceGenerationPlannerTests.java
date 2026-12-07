package com.velan.production.order.internal.domain;

import com.velan.production.shared.error.BusinessRuleException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PieceGenerationPlannerTests {

    private static final Instant NOW = Instant.parse("2026-12-07T04:00:00Z");

    @Test
    void plansCountsSerialLabelsStepOrderAndInitialStatuses() {
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID step3 = UUID.randomUUID();
        UUID step4 = UUID.randomUUID();
        UUID step5 = UUID.randomUUID();

        // Provide steps out of order to verify step_order sorting is preserved
        List<PieceGenerationPlanner.FrozenStepInput> steps = List.of(
                new PieceGenerationPlanner.FrozenStepInput(step5, 5, "QC"),
                new PieceGenerationPlanner.FrozenStepInput(step3, 3, "OPERATION"),
                new PieceGenerationPlanner.FrozenStepInput(step4, 4, "OPERATION"));

        PieceGenerationPlanner.GenerationPlan plan = PieceGenerationPlanner.plan(
                scId,
                "SC-100",
                List.of(new PieceGenerationPlanner.ProductInput(prodId, "Valve Body", 3, steps)),
                NOW);

        assertEquals(3, plan.pieces().size());
        assertEquals(9, plan.pieceOperations().size());
        assertEquals(1, plan.productCounts().size());
        assertEquals(3, plan.productCounts().getFirst().pieceCount());
        assertEquals(9, plan.productCounts().getFirst().operationCount());

        for (int i = 0; i < 3; i++) {
            PieceGenerationPlanner.PieceInsert p = plan.pieces().get(i);
            assertEquals(i + 1, p.serialNo());
            assertEquals("SC-100/Valve Body/00" + (i + 1), p.serialNumber());
            assertEquals("AWAITING_MATERIAL", p.status());
            assertFalse(p.isReplacement());
            assertEquals(0L, p.version());

            int opBase = i * 3;
            assertEquals(step3, plan.pieceOperations().get(opBase).snapshotStepId());
            assertEquals(step4, plan.pieceOperations().get(opBase + 1).snapshotStepId());
            assertEquals(step5, plan.pieceOperations().get(opBase + 2).snapshotStepId());
            for (int j = 0; j < 3; j++) {
                PieceGenerationPlanner.PieceOperationInsert op = plan.pieceOperations().get(opBase + j);
                assertEquals(p.id(), op.pieceId());
                assertEquals("PENDING", op.status());
                assertEquals(1, op.attemptNo());
                assertEquals(0L, op.version());
            }
        }
    }

    @Test
    void handlesWorstCase16ProductsBy150PiecesInMemory() {
        UUID scId = UUID.randomUUID();
        List<PieceGenerationPlanner.ProductInput> products = new ArrayList<>(16);
        for (int p = 1; p <= 16; p++) {
            List<PieceGenerationPlanner.FrozenStepInput> steps = new ArrayList<>(10);
            for (int s = 3; s <= 12; s++) {
                steps.add(new PieceGenerationPlanner.FrozenStepInput(UUID.randomUUID(), s, "OPERATION"));
            }
            products.add(new PieceGenerationPlanner.ProductInput(
                    UUID.randomUUID(), "Product-" + p, 150, steps));
        }

        PieceGenerationPlanner.GenerationPlan plan =
                PieceGenerationPlanner.plan(scId, "SC-MAX", products, NOW);

        assertEquals(2_400, plan.pieces().size());
        assertEquals(24_000, plan.pieceOperations().size());
        Set<String> uniqueLabels = new HashSet<>();
        for (PieceGenerationPlanner.PieceInsert piece : plan.pieces()) {
            assertTrue(uniqueLabels.add(piece.serialNumber()));
        }
        assertEquals(2_400, uniqueLabels.size());
    }

    @Test
    void handlesHmLmAndExtensionProductsIndependently() {
        UUID scId = UUID.randomUUID();
        UUID hmId = UUID.randomUUID();
        UUID lmId = UUID.randomUUID();
        UUID extId = UUID.randomUUID();
        List<PieceGenerationPlanner.FrozenStepInput> twoSteps = List.of(
                new PieceGenerationPlanner.FrozenStepInput(UUID.randomUUID(), 3, "OPERATION"),
                new PieceGenerationPlanner.FrozenStepInput(UUID.randomUUID(), 4, "QC"));

        PieceGenerationPlanner.GenerationPlan plan = PieceGenerationPlanner.plan(
                scId,
                "SC-SET",
                List.of(
                        new PieceGenerationPlanner.ProductInput(hmId, "Gate hm", 2, twoSteps),
                        new PieceGenerationPlanner.ProductInput(lmId, "Gate lm", 2, twoSteps),
                        new PieceGenerationPlanner.ProductInput(extId, "Extension Bar", 1, twoSteps)),
                NOW);

        assertEquals(5, plan.pieces().size());
        assertEquals(10, plan.pieceOperations().size());
        assertEquals("SC-SET/Gate hm/001", plan.pieces().get(0).serialNumber());
        assertEquals("SC-SET/Gate hm/002", plan.pieces().get(1).serialNumber());
        assertEquals("SC-SET/Gate lm/001", plan.pieces().get(2).serialNumber());
        assertEquals("SC-SET/Gate lm/002", plan.pieces().get(3).serialNumber());
        assertEquals("SC-SET/Extension Bar/001", plan.pieces().get(4).serialNumber());
    }

    @Test
    void rejectsZeroStepsAndInvalidQuantities() {
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        List<PieceGenerationPlanner.FrozenStepInput> oneStep = List.of(
                new PieceGenerationPlanner.FrozenStepInput(UUID.randomUUID(), 3, "OPERATION"));

        assertThrows(BusinessRuleException.class, () -> PieceGenerationPlanner.plan(
                scId, "SC-1",
                List.of(new PieceGenerationPlanner.ProductInput(prodId, "Part", 5, List.of())),
                NOW));

        assertThrows(BusinessRuleException.class, () -> PieceGenerationPlanner.plan(
                scId, "SC-1",
                List.of(new PieceGenerationPlanner.ProductInput(prodId, "Part", 0, oneStep)),
                NOW));

        assertThrows(BusinessRuleException.class, () -> PieceGenerationPlanner.plan(
                scId, "SC-1",
                List.of(new PieceGenerationPlanner.ProductInput(prodId, "Part", 151, oneStep)),
                NOW));
    }

    @Test
    void chunksExactMultiplesRemainderAndEmptyList() {
        assertTrue(PieceGenerationPlanner.chunk(List.of(), 500).isEmpty());

        List<Integer> exact = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            exact.add(i);
        }
        List<List<Integer>> exactChunks = PieceGenerationPlanner.chunk(exact, 500);
        assertEquals(2, exactChunks.size());
        assertEquals(500, exactChunks.get(0).size());
        assertEquals(500, exactChunks.get(1).size());

        List<Integer> remainder = new ArrayList<>(exact);
        remainder.add(1000);
        List<List<Integer>> remChunks = PieceGenerationPlanner.chunk(remainder, 500);
        assertEquals(3, remChunks.size());
        assertEquals(500, remChunks.get(0).size());
        assertEquals(500, remChunks.get(1).size());
        assertEquals(1, remChunks.get(2).size());
    }
}
