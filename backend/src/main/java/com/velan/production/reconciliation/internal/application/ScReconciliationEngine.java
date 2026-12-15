package com.velan.production.reconciliation.internal.application;

import com.velan.production.reconciliation.internal.application.ScReconciliationData.OpenAttentionRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.ProductionScProductRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.ProductionScRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.RmRegistryRow;
import com.velan.production.reconciliation.internal.application.ScReconciliationData.RmScItemSnapshot;
import com.velan.production.reconciliation.internal.domain.ReconciliationFingerprint;
import com.velan.production.reconciliation.internal.domain.ReconciliationMismatchType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Read-only comparison engine for Size Cards, quantities, and material issue status (Production vs RM).
 */
public class ScReconciliationEngine {

    private static final String STATUS_CANCELLED = "CANCELLED";
    private static final String REASON_RM_SC_DELETED = "RM_SC_DELETED";

    public List<ReconciliationFinding> evaluate(ScReconciliationData data) {
        List<ReconciliationFinding> findings = new ArrayList<>();

        Map<String, ProductionScRow> prodByRmScRef = new HashMap<>();
        Map<String, ProductionScRow> prodByNormScNumber = new HashMap<>();
        for (ProductionScRow sc : data.productionScs()) {
            if (sc.rmScRef() != null && !sc.rmScRef().isBlank()) {
                prodByRmScRef.put(sc.rmScRef().trim(), sc);
            }
            if (sc.scNumber() != null && !sc.scNumber().isBlank()) {
                prodByNormScNumber.put(normScNumber(sc.scNumber()), sc);
            }
        }

        Map<String, OpenAttentionRow> openAttentionByRmScId = new HashMap<>();
        for (OpenAttentionRow att : data.openAttentions()) {
            if (att.rmScId() != null && !att.rmScId().isBlank()) {
                openAttentionByRmScId.putIfAbsent(att.rmScId().trim(), att);
            }
        }

        Set<UUID> openProposedRevisionScIds = new HashSet<>(data.scsWithOpenProposedRevision());

        Map<UUID, List<ProductionScProductRow>> productsByScId = new HashMap<>();
        for (ProductionScProductRow p : data.productionProducts()) {
            productsByScId.computeIfAbsent(p.scId(), k -> new ArrayList<>()).add(p);
        }

        // 1. SC_MISSING_IN_PRODUCTION (Q42-12, Q42-13)
        for (RmRegistryRow reg : data.rmRegistryRows()) {
            if (reg.isBaseline() && reg.importedScId() == null) {
                continue;
            }
            if (reg.importedScId() != null) {
                continue;
            }
            String normNum = normScNumber(reg.scNumber());
            if (!normNum.isEmpty() && prodByNormScNumber.containsKey(normNum)) {
                continue;
            }
            String rmStatus = reg.rmStatus() == null ? "" : reg.rmStatus().trim().toUpperCase(Locale.ROOT);
            if ("DRAFT".equals(rmStatus) || "REJECTED".equals(rmStatus)) {
                continue;
            }
            OpenAttentionRow openAtt = openAttentionByRmScId.get(reg.rmScId().trim());
            boolean eligibleStatus = "SUBMITTED".equals(rmStatus) || "STORES_PENDING".equals(rmStatus);
            if (!eligibleStatus && openAtt == null) {
                continue;
            }

            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("rmScId", reg.rmScId());
            detail.put("scNumber", reg.scNumber());
            detail.put("rmStatus", rmStatus);
            if (openAtt != null) {
                detail.put("attentionId", openAtt.attentionId().toString());
                detail.put("attentionReasonCode", openAtt.reasonCode());
            }

            findings.add(new ReconciliationFinding(
                    ReconciliationMismatchType.SC_MISSING_IN_PRODUCTION,
                    ReconciliationMismatchType.SC_MISSING_IN_PRODUCTION.defaultSeverity(),
                    ReconciliationFingerprint.computeFingerprint(
                            ReconciliationMismatchType.SC_MISSING_IN_PRODUCTION, reg.rmScId(), ""),
                    ReconciliationFingerprint.computeValueHash(rmStatus, openAtt != null ? openAtt.attentionId().toString() : ""),
                    reg.scNumber() != null ? reg.scNumber() : reg.rmScId(),
                    "RM Size Card " + reg.scNumber() + " (" + rmStatus + ") is missing in Production",
                    detail));
        }

        // 2. SC_MISSING_IN_RM (reuse open RM_SC_DELETED attention only)
        for (OpenAttentionRow att : data.openAttentions()) {
            if (!REASON_RM_SC_DELETED.equals(att.reasonCode())) {
                continue;
            }
            ProductionScRow prod = att.rmScId() != null ? prodByRmScRef.get(att.rmScId().trim()) : null;
            if (prod != null && STATUS_CANCELLED.equalsIgnoreCase(prod.status())) {
                continue;
            }
            String entityKey = att.rmScId() != null && !att.rmScId().isBlank() ? att.rmScId().trim() : att.attentionId().toString();
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("attentionId", att.attentionId().toString());
            detail.put("rmScId", att.rmScId());
            detail.put("scNumber", att.scNumber());

            findings.add(new ReconciliationFinding(
                    ReconciliationMismatchType.SC_MISSING_IN_RM,
                    ReconciliationMismatchType.SC_MISSING_IN_RM.defaultSeverity(),
                    ReconciliationFingerprint.computeFingerprint(
                            ReconciliationMismatchType.SC_MISSING_IN_RM, entityKey, ""),
                    ReconciliationFingerprint.computeValueHash(att.attentionId().toString(), att.rmScId()),
                    att.scNumber() != null ? att.scNumber() : entityKey,
                    "Size Card " + att.scNumber() + " is flagged as deleted/missing in RM",
                    detail));
        }

        // 3, 4, 5: Quantity, Pending Revision, and Material Issue checks for RM-linked non-cancelled SCs
        Map<String, RmRegistryRow> regByNormScNumber = new HashMap<>();
        for (RmRegistryRow reg : data.rmRegistryRows()) {
            String norm = normScNumber(reg.scNumber());
            if (!norm.isEmpty()) {
                regByNormScNumber.putIfAbsent(norm, reg);
            }
        }

        for (ProductionScRow sc : data.productionScs()) {
            if (STATUS_CANCELLED.equalsIgnoreCase(sc.status())) {
                continue;
            }
            String rmScId = sc.rmScRef() != null && !sc.rmScRef().isBlank() ? sc.rmScRef().trim() : null;
            if (rmScId == null) {
                RmRegistryRow matched = regByNormScNumber.get(normScNumber(sc.scNumber()));
                if (matched != null) {
                    rmScId = matched.rmScId();
                }
            }
            if (rmScId == null) {
                continue; // Purely manual/Excel SC — never flagged
            }

            List<ProductionScProductRow> prodItems = productsByScId.getOrDefault(sc.scId(), List.of());

            // 4. SC_PENDING_REVISION supersedes quantity mismatch
            if (openProposedRevisionScIds.contains(sc.scId())) {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("scId", sc.scId().toString());
                detail.put("rmScId", rmScId);
                detail.put("scNumber", sc.scNumber());
                findings.add(new ReconciliationFinding(
                        ReconciliationMismatchType.SC_PENDING_REVISION,
                        ReconciliationMismatchType.SC_PENDING_REVISION.defaultSeverity(),
                        ReconciliationFingerprint.computeFingerprint(
                                ReconciliationMismatchType.SC_PENDING_REVISION, sc.scId().toString(), ""),
                        ReconciliationFingerprint.computeValueHash(sc.scId().toString(), "PROPOSED"),
                        sc.scNumber(),
                        "Size Card " + sc.scNumber() + " has an open PROPOSED RM revision",
                        detail));
            } else {
                // 3. SC_QUANTITY_MISMATCH per rm_item_id (HM + LM = RM quantity)
                List<RmScItemSnapshot> rmItems = data.rmScItemsByRmScId().getOrDefault(rmScId, List.of());
                Map<String, BigDecimal> rmQtyByItem = new LinkedHashMap<>();
                for (RmScItemSnapshot item : rmItems) {
                    if (item.rmItemId() != null && !item.rmItemId().isBlank()) {
                        rmQtyByItem.merge(item.rmItemId().trim(), item.quantity() != null ? item.quantity() : BigDecimal.ZERO, (a, b) -> a.add(b));
                    }
                }
                Map<String, BigDecimal> prodQtyByItem = new LinkedHashMap<>();
                for (ProductionScProductRow p : prodItems) {
                    if (p.rmItemId() != null && !p.rmItemId().isBlank()) {
                        prodQtyByItem.merge(p.rmItemId().trim(), p.quantity() != null ? p.quantity() : BigDecimal.ZERO, (a, b) -> a.add(b));
                    }
                }
                Set<String> allItemIds = new HashSet<>(rmQtyByItem.keySet());
                allItemIds.addAll(prodQtyByItem.keySet());
                for (String rmItemId : allItemIds) {
                    BigDecimal rmQty = rmQtyByItem.get(rmItemId);
                    BigDecimal prodQty = prodQtyByItem.get(rmItemId);
                    boolean match = rmQty != null && prodQty != null && rmQty.compareTo(prodQty) == 0;
                    if (!match) {
                        Map<String, Object> detail = new LinkedHashMap<>();
                        detail.put("scId", sc.scId().toString());
                        detail.put("rmScId", rmScId);
                        detail.put("rmItemId", rmItemId);
                        detail.put("productionQty", prodQty);
                        detail.put("rmQty", rmQty);
                        findings.add(new ReconciliationFinding(
                                ReconciliationMismatchType.SC_QUANTITY_MISMATCH,
                                ReconciliationMismatchType.SC_QUANTITY_MISMATCH.defaultSeverity(),
                                ReconciliationFingerprint.computeFingerprint(
                                        ReconciliationMismatchType.SC_QUANTITY_MISMATCH, sc.scId().toString(), rmItemId),
                                ReconciliationFingerprint.computeValueHash(
                                        prodQty != null ? prodQty.stripTrailingZeros().toPlainString() : "MISSING",
                                        rmQty != null ? rmQty.stripTrailingZeros().toPlainString() : "MISSING"),
                                sc.scNumber(),
                                "Quantity mismatch on SC " + sc.scNumber() + " item " + rmItemId
                                        + " (Production=" + prodQty + ", RM=" + rmQty + ")",
                                detail));
                    }
                }
            }

            // 5. MATERIAL_ISSUE_MISMATCH (Q42-11: issued yes/no only, guarded by materialPollSucceededOnce)
            if (data.materialPollSucceededOnce()) {
                for (ProductionScProductRow p : prodItems) {
                    if (p.rmItemId() == null || p.rmItemId().isBlank()) {
                        continue;
                    }
                    String key = normScNumber(sc.scNumber()) + "|" + p.rmItemId().trim();
                    boolean rmIssued = Boolean.TRUE.equals(data.rmMaterialIssuedByKey().get(key));
                    if (p.materialIssued() != rmIssued) {
                        Map<String, Object> detail = new LinkedHashMap<>();
                        detail.put("scId", sc.scId().toString());
                        detail.put("scProductId", p.scProductId().toString());
                        detail.put("rmItemId", p.rmItemId().trim());
                        detail.put("productionIssued", p.materialIssued());
                        detail.put("rmIssued", rmIssued);
                        findings.add(new ReconciliationFinding(
                                ReconciliationMismatchType.MATERIAL_ISSUE_MISMATCH,
                                ReconciliationMismatchType.MATERIAL_ISSUE_MISMATCH.defaultSeverity(),
                                ReconciliationFingerprint.computeFingerprint(
                                        ReconciliationMismatchType.MATERIAL_ISSUE_MISMATCH,
                                        p.scProductId().toString(),
                                        p.rmItemId().trim()),
                                ReconciliationFingerprint.computeValueHash(
                                        Boolean.toString(p.materialIssued()),
                                        Boolean.toString(rmIssued)),
                                sc.scNumber(),
                                "Material issue mismatch on SC " + sc.scNumber() + " item " + p.rmItemId().trim()
                                        + " (Production=" + p.materialIssued() + ", RM=" + rmIssued + ")",
                                detail));
                    }
                }
            }
        }

        return findings;
    }

    private static String normScNumber(String scNumber) {
        return scNumber == null ? "" : scNumber.trim().toUpperCase(Locale.ROOT);
    }
}
