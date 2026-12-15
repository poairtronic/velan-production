package com.velan.production.reconciliation.internal.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Batched read-only snapshot inputs for Size Card, quantity, and material reconciliation.
 */
public record ScReconciliationData(
        List<RmRegistryRow> rmRegistryRows,
        List<ProductionScRow> productionScs,
        List<ProductionScProductRow> productionProducts,
        List<OpenAttentionRow> openAttentions,
        List<UUID> scsWithOpenProposedRevision,
        Map<String, List<RmScItemSnapshot>> rmScItemsByRmScId,
        boolean materialPollSucceededOnce,
        Map<String, Boolean> rmMaterialIssuedByKey) {

    public record RmRegistryRow(
            String rmScId,
            String scNumber,
            String rmStatus,
            boolean isBaseline,
            UUID importedScId) {
    }

    public record ProductionScRow(
            UUID scId,
            String scNumber,
            String status,
            String rmScRef) {
    }

    public record ProductionScProductRow(
            UUID scProductId,
            UUID scId,
            String rmItemId,
            String setHalf,
            BigDecimal quantity,
            boolean materialIssued) {
    }

    public record OpenAttentionRow(
            UUID attentionId,
            String rmScId,
            String scNumber,
            String reasonCode) {
    }

    public record RmScItemSnapshot(
            String rmItemId,
            BigDecimal quantity) {
    }
}
