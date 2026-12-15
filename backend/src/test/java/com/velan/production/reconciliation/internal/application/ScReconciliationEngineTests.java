package com.velan.production.reconciliation.internal.application;

import com.velan.production.reconciliation.internal.application.ScReconciliationData.OpenAttentionRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.ProductionScProductRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.ProductionScRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.RmRegistryRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.RmScItemSnapshot;
import com.velan.production.reconciliation.internal.domain.ReconciliationMismatchType;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScReconciliationEngineTests {

    private final ScReconciliationEngine engine = new ScReconciliationEngine();

    @Test
    void missingInProductionFollowsQ42_13AndQ42_12() {
        UUID attId = UUID.randomUUID();
        ScReconciliationData data = new ScReconciliationData(
                List.of(
                        new RmRegistryRow("rm-1", "SC-101", "STORES_PENDING", false, null),
                        new RmRegistryRow("rm-2", "SC-102", "ISSUED", false, null), // no attention -> not mismatch
                        new RmRegistryRow("rm-3", "SC-103", "ISSUED", false, null), // has attention -> mismatch
                        new RmRegistryRow("rm-4", "SC-104", "STORES_PENDING", true, null), // baseline -> excluded
                        new RmRegistryRow("rm-5", " sc-105 ", "SUBMITTED", false, null) // matches manual SC by sc_number
                ),
                List.of(new ProductionScRow(UUID.randomUUID(), "SC-105", "ACTIVE", null)),
                List.of(),
                List.of(new OpenAttentionRow(attId, "rm-3", "SC-103", "PRODUCT_NOT_FOUND")),
                List.of(),
                Map.of(),
                false,
                Map.of());

        List<ReconciliationFinding> findings = engine.evaluate(data);
        assertEquals(2, findings.size());
        assertTrue(findings.stream().allMatch(f -> f.mismatchType() == ReconciliationMismatchType.SC_MISSING_IN_PRODUCTION));
        ReconciliationFinding attFinding = findings.stream()
                .filter(f -> "SC-103".equals(f.entityRef()))
                .findFirst()
                .orElseThrow();
        assertEquals(attId.toString(), attFinding.detail().get("attentionId"));
    }

    @Test
    void missingInRmUsesOpenRmScDeletedAttentionAndExcludesCancelled() {
        UUID attActive = UUID.randomUUID();
        UUID attCancelled = UUID.randomUUID();
        ScReconciliationData data = new ScReconciliationData(
                List.of(),
                List.of(
                        new ProductionScRow(UUID.randomUUID(), "SC-201", "ACTIVE", "rm-201"),
                        new ProductionScRow(UUID.randomUUID(), "SC-202", "CANCELLED", "rm-202")),
                List.of(),
                List.of(
                        new OpenAttentionRow(attActive, "rm-201", "SC-201", "RM_SC_DELETED"),
                        new OpenAttentionRow(attCancelled, "rm-202", "SC-202", "RM_SC_DELETED")),
                List.of(),
                Map.of(),
                false,
                Map.of());

        List<ReconciliationFinding> findings = engine.evaluate(data);
        assertEquals(1, findings.size());
        assertEquals(ReconciliationMismatchType.SC_MISSING_IN_RM, findings.getFirst().mismatchType());
        assertEquals("SC-201", findings.getFirst().entityRef());
    }

    @Test
    void quantityCheckSumsSetHalvesAndPendingRevisionSupersedesMismatch() {
        UUID scSet = UUID.randomUUID();
        UUID scRev = UUID.randomUUID();
        ScReconciliationData data = new ScReconciliationData(
                List.of(),
                List.of(
                        new ProductionScRow(scSet, "SC-301", "ACTIVE", "rm-301"),
                        new ProductionScRow(scRev, "SC-302", "ACTIVE", "rm-302")),
                List.of(
                        new ProductionScProductRow(UUID.randomUUID(), scSet, "item-1", "HM", new BigDecimal("5"), false),
                        new ProductionScProductRow(UUID.randomUUID(), scSet, "item-1", "LM", new BigDecimal("5"), false),
                        new ProductionScProductRow(UUID.randomUUID(), scSet, "item-2", null, new BigDecimal("3"), false),
                        new ProductionScProductRow(UUID.randomUUID(), scRev, "item-3", null, new BigDecimal("1"), false)),
                List.of(),
                List.of(scRev),
                Map.of(
                        "rm-301", List.of(
                                new RmScItemSnapshot("item-1", new BigDecimal("10")), // matches HM+LM
                                new RmScItemSnapshot("item-2", new BigDecimal("4"))), // mismatch
                        "rm-302", List.of(new RmScItemSnapshot("item-3", new BigDecimal("9")))),
                false,
                Map.of());

        List<ReconciliationFinding> findings = engine.evaluate(data);
        assertEquals(2, findings.size());
        assertTrue(findings.stream().anyMatch(f ->
                f.mismatchType() == ReconciliationMismatchType.SC_QUANTITY_MISMATCH && "SC-301".equals(f.entityRef())));
        assertTrue(findings.stream().anyMatch(f ->
                f.mismatchType() == ReconciliationMismatchType.SC_PENDING_REVISION && "SC-302".equals(f.entityRef())));
    }

    @Test
    void materialIssueCheckRespectsQ42_11Guards() {
        UUID scLinked = UUID.randomUUID();
        UUID scManual = UUID.randomUUID();
        ScReconciliationData baseData = new ScReconciliationData(
                List.of(),
                List.of(
                        new ProductionScRow(scLinked, "SC-401", "ACTIVE", "rm-401"),
                        new ProductionScRow(scManual, "SC-402", "ACTIVE", null)), // manual SC -> never flagged
                List.of(
                        new ProductionScProductRow(UUID.randomUUID(), scLinked, "item-1", null, new BigDecimal("5"), true),
                        new ProductionScProductRow(UUID.randomUUID(), scManual, "item-2", null, new BigDecimal("5"), true)),
                List.of(),
                List.of(),
                Map.of("rm-401", List.of(new RmScItemSnapshot("item-1", new BigDecimal("5")))),
                false, // guard 2: poll never succeeded
                Map.of());

        assertTrue(engine.evaluate(baseData).isEmpty());

        ScReconciliationData pollSucceeded = new ScReconciliationData(
                baseData.rmRegistryRows(),
                baseData.productionScs(),
                baseData.productionProducts(),
                baseData.openAttentions(),
                baseData.scsWithOpenProposedRevision(),
                baseData.rmScItemsByRmScId(),
                true,
                Map.of());

        List<ReconciliationFinding> findings = engine.evaluate(pollSucceeded);
        assertEquals(1, findings.size());
        assertEquals(ReconciliationMismatchType.MATERIAL_ISSUE_MISMATCH, findings.getFirst().mismatchType());
        assertEquals("SC-401", findings.getFirst().entityRef());
    }
}
