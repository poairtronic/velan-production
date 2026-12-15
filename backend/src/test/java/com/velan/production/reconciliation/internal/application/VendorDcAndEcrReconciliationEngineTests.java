package com.velan.production.reconciliation.internal.application;

import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.EcrOutboxRow;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.RmVendorDcLine;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.VendorDcAttentionRow;
import com.velan.production.reconciliation.internal.application.VendorDcAndEcrReconciliationData.VendorDcTrackerRow;
import com.velan.production.reconciliation.internal.domain.ReconciliationMismatchType;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VendorDcAndEcrReconciliationEngineTests {

    private final VendorDcAndEcrReconciliationEngine engine = new VendorDcAndEcrReconciliationEngine();

    @Test
    void vendorDcQtyAndStatusChecksFollowQ42_14() {
        UUID scId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-15T10:00:00Z");
        VendorDcAndEcrReconciliationData data = new VendorDcAndEcrReconciliationData(
                now.minusSeconds(3600),
                now,
                List.of(new RmVendorDcLine("dc-1", "line-1", "DC-101", 10, 4, "PARTIAL", now, now)),
                List.of(
                        // Split set rows: SUM(quantity_sent) = 5+5 = 10; rm_received_qty = 4 (not summed!)
                        new VendorDcTrackerRow(UUID.randomUUID(), scId, "RM", "OPEN", "dc-1", "line-1", "DC-101", 5, 4, "PARTIAL"),
                        new VendorDcTrackerRow(UUID.randomUUID(), scId, "RM", "OPEN", "dc-1", "line-1", "DC-101", 5, 4, "NOT_RECEIVED")),
                List.of(),
                Set.of(),
                List.of(),
                List.of());

        List<ReconciliationFinding> findings = engine.evaluate(data);
        assertEquals(1, findings.size());
        assertEquals(ReconciliationMismatchType.VENDOR_DC_STATUS_MISMATCH, findings.getFirst().mismatchType());
    }

    @Test
    void vendorDcUnlinkedRespectsCutoverDismissedAndOpenAttentionQ42_15() {
        Instant cutover = Instant.parse("2026-12-15T08:00:00Z");
        Instant now = Instant.parse("2026-12-15T10:00:00Z");
        UUID openAttId = UUID.randomUUID();

        VendorDcAndEcrReconciliationData data = new VendorDcAndEcrReconciliationData(
                cutover,
                now,
                List.of(
                        new RmVendorDcLine("dc-pre", "l1", "DC-PRE", 5, 0, "NOT_RECEIVED", cutover.minusSeconds(60), now),
                        new RmVendorDcLine("dc-dis", "l1", "DC-DIS", 5, 0, "NOT_RECEIVED", cutover.plusSeconds(60), now),
                        new RmVendorDcLine("dc-open", "l1", "DC-OPEN", 5, 0, "NOT_RECEIVED", cutover.plusSeconds(60), now)),
                List.of(),
                List.of(
                        new VendorDcAttentionRow(UUID.randomUUID(), "dc-dis", "l1", "DISMISSED"),
                        new VendorDcAttentionRow(openAttId, "dc-open", "l1", "OPEN")),
                Set.of(),
                List.of(),
                List.of());

        List<ReconciliationFinding> findings = engine.evaluate(data);
        assertEquals(1, findings.size());
        assertEquals(ReconciliationMismatchType.VENDOR_DC_UNLINKED, findings.getFirst().mismatchType());
        assertEquals(openAttId.toString(), findings.getFirst().detail().get("attentionId"));
    }

    @Test
    void ecrChecksDetectDeadLetterAmbiguousPendingStaleAndSentNoReport() {
        Instant now = Instant.parse("2026-12-15T10:00:00Z");
        VendorDcAndEcrReconciliationData data = new VendorDcAndEcrReconciliationData(
                null,
                now,
                List.of(),
                List.of(),
                List.of(),
                Set.of(),
                List.of(
                        new EcrOutboxRow(UUID.randomUUID(), UUID.randomUUID(), "DEAD_LETTER", null, now),
                        new EcrOutboxRow(UUID.randomUUID(), UUID.randomUUID(), "AMBIGUOUS_TIMEOUT", null, now),
                        new EcrOutboxRow(UUID.randomUUID(), UUID.randomUUID(), "PENDING", null, now.minusSeconds(1801)),
                        new EcrOutboxRow(UUID.randomUUID(), UUID.randomUUID(), "PENDING", null, now.minusSeconds(600)), // not stale
                        new EcrOutboxRow(UUID.randomUUID(), UUID.randomUUID(), "SENT", null, now),
                        new EcrOutboxRow(UUID.randomUUID(), UUID.randomUUID(), "SENT", "ECR-001", now)), // ok
                List.of());

        List<ReconciliationFinding> findings = engine.evaluate(data);
        assertEquals(4, findings.size());
        assertTrue(findings.stream().anyMatch(f -> f.mismatchType() == ReconciliationMismatchType.ECR_DEAD_LETTER));
        assertTrue(findings.stream().anyMatch(f -> f.mismatchType() == ReconciliationMismatchType.ECR_AMBIGUOUS_TIMEOUT));
        assertTrue(findings.stream().anyMatch(f -> f.mismatchType() == ReconciliationMismatchType.ECR_PENDING_STALE));
        assertTrue(findings.stream().anyMatch(f -> f.mismatchType() == ReconciliationMismatchType.ECR_SENT_NO_REPORT));
    }
}
