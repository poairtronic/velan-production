package com.velan.production.reconciliation.internal.application;

import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.EcrOutboxRow;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.QcExceptionEcrRow;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.RmVendorDcLine;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.VendorDcAttentionRow;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.VendorDcTrackerRow;
import com.velan.production.reconciliation.internal.domain.ReconciliationFingerprint;
import com.velan.production.reconciliation.internal.domain.ReconciliationMismatchType;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Read-only comparison engine for Vendor DCs (Production vs RM) and ECR outbox/exceptions.
 */
public class VendorDcAndEcrReconciliationEngine {

    private static final Duration ECR_PENDING_STALE_THRESHOLD = Duration.ofMinutes(30);

    public List<ReconciliationFinding> evaluate(VendorDcAndEcrReconciliationData data) {
        List<ReconciliationFinding> findings = new ArrayList<>();

        Map<String, List<VendorDcTrackerRow>> rmTrackersByLineKey = new HashMap<>();
        for (VendorDcTrackerRow t : data.trackerRows()) {
            if (!"RM".equalsIgnoreCase(t.source()) || t.rmDcId() == null || t.rmDcLineKey() == null) {
                continue;
            }
            String key = lineKey(t.rmDcId(), t.rmDcLineKey());
            rmTrackersByLineKey.computeIfAbsent(key, k -> new ArrayList<>()).add(t);
        }

        Map<String, VendorDcAttentionRow> attentionByLineKey = new HashMap<>();
        for (VendorDcAttentionRow att : data.attentionRows()) {
            if (att.rmDcId() != null && att.rmDcLineKey() != null) {
                attentionByLineKey.putIfAbsent(lineKey(att.rmDcId(), att.rmDcLineKey()), att);
            }
        }

        // 1. Vendor DC checks (Q42-14, Q42-15)
        for (RmVendorDcLine rmLine : data.rmVendorDcLines()) {
            String key = lineKey(rmLine.rmDcId(), rmLine.rmDcLineKey());
            VendorDcAttentionRow att = attentionByLineKey.get(key);
            if (att != null && "DISMISSED".equalsIgnoreCase(att.status())) {
                continue;
            }

            List<VendorDcTrackerRow> trackers = rmTrackersByLineKey.getOrDefault(key, List.of());
            if (trackers.isEmpty()) {
                if (data.vendorDcCutoverAt() == null) {
                    continue;
                }
                Instant effectiveCreated = rmLine.rmCreatedAt() != null ? rmLine.rmCreatedAt() : rmLine.firstSeenAt();
                if (effectiveCreated != null && effectiveCreated.isBefore(data.vendorDcCutoverAt())) {
                    continue;
                }

                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("rmDcId", rmLine.rmDcId());
                detail.put("rmDcLineKey", rmLine.rmDcLineKey());
                detail.put("dcNumber", rmLine.dcNumber());
                if (att != null && "OPEN".equalsIgnoreCase(att.status())) {
                    detail.put("attentionId", att.attentionId().toString());
                }
                findings.add(new ReconciliationFinding(
                        ReconciliationMismatchType.VENDOR_DC_UNLINKED,
                        ReconciliationMismatchType.VENDOR_DC_UNLINKED.defaultSeverity(),
                        ReconciliationFingerprint.computeFingerprint(
                                ReconciliationMismatchType.VENDOR_DC_UNLINKED, rmLine.rmDcId(), rmLine.rmDcLineKey()),
                        ReconciliationFingerprint.computeValueHash(
                                rmLine.dcNumber(), Integer.toString(rmLine.dispatchedQty()), rmLine.returnStatus()),
                        rmLine.dcNumber() != null ? rmLine.dcNumber() : rmLine.rmDcId(),
                        "RM Vendor DC " + rmLine.dcNumber() + " line " + rmLine.rmDcLineKey() + " is unlinked in Production",
                        detail));
                continue;
            }

            // Exclude if all trackers for this line belong to cancelled SCs
            boolean allCancelledSc = trackers.stream().allMatch(t -> t.scId() != null && data.cancelledScIds().contains(t.scId()));
            if (allCancelledSc) {
                continue;
            }

            int totalSent = trackers.stream().mapToInt(VendorDcTrackerRow::quantitySent).sum();
            int prodReceived = trackers.getFirst().rmReceivedQty(); // compared once per line, never summed
            if (totalSent != rmLine.dispatchedQty() || prodReceived != rmLine.receivedQty()) {
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("rmDcId", rmLine.rmDcId());
                detail.put("rmDcLineKey", rmLine.rmDcLineKey());
                detail.put("dcNumber", rmLine.dcNumber());
                detail.put("productionSentSum", totalSent);
                detail.put("rmDispatchedQty", rmLine.dispatchedQty());
                detail.put("productionReceivedQty", prodReceived);
                detail.put("rmReceivedQty", rmLine.receivedQty());
                findings.add(new ReconciliationFinding(
                        ReconciliationMismatchType.VENDOR_DC_QTY_MISMATCH,
                        ReconciliationMismatchType.VENDOR_DC_QTY_MISMATCH.defaultSeverity(),
                        ReconciliationFingerprint.computeFingerprint(
                                ReconciliationMismatchType.VENDOR_DC_QTY_MISMATCH, rmLine.rmDcId(), rmLine.rmDcLineKey()),
                        ReconciliationFingerprint.computeValueHash(
                                Integer.toString(totalSent), Integer.toString(rmLine.dispatchedQty()),
                                Integer.toString(prodReceived), Integer.toString(rmLine.receivedQty())),
                        rmLine.dcNumber(),
                        "Vendor DC " + rmLine.dcNumber() + " quantity mismatch",
                        detail));
            }

            // Status mismatch: RM returnStatus vs tracker rm_return_status (skip SHORT_CLOSED / CANCELLED)
            for (VendorDcTrackerRow t : trackers) {
                if ("SHORT_CLOSED".equalsIgnoreCase(t.status()) || "CANCELLED".equalsIgnoreCase(t.status())) {
                    continue;
                }
                if (t.scId() != null && data.cancelledScIds().contains(t.scId())) {
                    continue;
                }
                String rmStatus = norm(rmLine.returnStatus());
                String prodRmStatus = norm(t.rmReturnStatus());
                if (!Objects.equals(rmStatus, prodRmStatus)) {
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("trackerId", t.trackerId().toString());
                    detail.put("rmDcId", rmLine.rmDcId());
                    detail.put("rmDcLineKey", rmLine.rmDcLineKey());
                    detail.put("productionRmReturnStatus", prodRmStatus);
                    detail.put("rmReturnStatus", rmStatus);
                    findings.add(new ReconciliationFinding(
                            ReconciliationMismatchType.VENDOR_DC_STATUS_MISMATCH,
                            ReconciliationMismatchType.VENDOR_DC_STATUS_MISMATCH.defaultSeverity(),
                            ReconciliationFingerprint.computeFingerprint(
                                    ReconciliationMismatchType.VENDOR_DC_STATUS_MISMATCH, t.trackerId().toString(), rmLine.rmDcLineKey()),
                            ReconciliationFingerprint.computeValueHash(prodRmStatus, rmStatus),
                            rmLine.dcNumber(),
                            "Vendor DC " + rmLine.dcNumber() + " return status mismatch (Production=" + prodRmStatus + ", RM=" + rmStatus + ")",
                            detail));
                }
            }
        }

        // 2. ECR Outbox & qc_exceptions checks (Q42-8)
        Map<UUID, QcExceptionEcrRow> exceptionById = new HashMap<>();
        for (QcExceptionEcrRow ex : data.qcExceptionRows()) {
            exceptionById.put(ex.exceptionId(), ex);
        }

        Instant staleCutoff = data.now().minus(ECR_PENDING_STALE_THRESHOLD);
        for (EcrOutboxRow ob : data.ecrOutboxRows()) {
            String status = norm(ob.status());
            ReconciliationMismatchType type = switch (status) {
                case "DEAD_LETTER" -> ReconciliationMismatchType.ECR_DEAD_LETTER;
                case "AMBIGUOUS_TIMEOUT" -> ReconciliationMismatchType.ECR_AMBIGUOUS_TIMEOUT;
                case "PENDING" -> (ob.createdAt() != null && ob.createdAt().isBefore(staleCutoff))
                        ? ReconciliationMismatchType.ECR_PENDING_STALE : null;
                case "SENT" -> (ob.ecrReportNumber() == null || ob.ecrReportNumber().isBlank())
                        ? ReconciliationMismatchType.ECR_SENT_NO_REPORT : null;
                default -> null;
            };
            if (type == null) {
                continue;
            }
            QcExceptionEcrRow ex = ob.aggregateId() != null ? exceptionById.get(ob.aggregateId()) : null;
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("outboxEventId", ob.outboxEventId().toString());
            detail.put("status", status);
            if (ex != null) {
                detail.put("exceptionId", ex.exceptionId().toString());
            }
            findings.add(new ReconciliationFinding(
                    type,
                    type.defaultSeverity(),
                    ReconciliationFingerprint.computeFingerprint(type, ob.outboxEventId().toString(), ""),
                    ReconciliationFingerprint.computeValueHash(status, ob.ecrReportNumber()),
                    ob.outboxEventId().toString(),
                    "ECR outbox event " + ob.outboxEventId() + " is " + type.name(),
                    detail));
        }

        return findings;
    }

    private static String lineKey(String rmDcId, String rmDcLineKey) {
        return rmDcId.trim() + "|" + rmDcLineKey.trim();
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toUpperCase(Locale.ROOT);
    }
}
