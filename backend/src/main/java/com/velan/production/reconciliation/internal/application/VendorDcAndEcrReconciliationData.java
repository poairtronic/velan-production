package com.velan.production.reconciliation.internal.application;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Batched read-only snapshot inputs for Vendor DC and ECR reconciliation.
 */
public record VendorDcAndEcrReconciliationData(
        Instant vendorDcCutoverAt,
        Instant now,
        List<RmVendorDcLine> rmVendorDcLines,
        List<VendorDcTrackerRow> trackerRows,
        List<VendorDcAttentionRow> attentionRows,
        Set<UUID> cancelledScIds,
        List<EcrOutboxRow> ecrOutboxRows,
        List<QcExceptionEcrRow> qcExceptionRows) {

    public record RmVendorDcLine(
            String rmDcId,
            String rmDcLineKey,
            String dcNumber,
            int dispatchedQty,
            int receivedQty,
            String returnStatus,
            Instant rmCreatedAt,
            Instant firstSeenAt) {
    }

    public record VendorDcTrackerRow(
            UUID trackerId,
            UUID scId,
            String source,
            String status,
            String rmDcId,
            String rmDcLineKey,
            String dcNumber,
            int quantitySent,
            int rmReceivedQty,
            String rmReturnStatus) {
    }

    public record VendorDcAttentionRow(
            UUID attentionId,
            String rmDcId,
            String rmDcLineKey,
            String status) {
    }

    public record EcrOutboxRow(
            UUID outboxEventId,
            UUID aggregateId,
            String status,
            String ecrReportNumber,
            Instant createdAt) {
    }

    public record QcExceptionEcrRow(
            UUID exceptionId,
            UUID scId,
            String ecrStatus,
            String ecrReportNumber,
            UUID ecrOutboxEventId) {
    }
}
