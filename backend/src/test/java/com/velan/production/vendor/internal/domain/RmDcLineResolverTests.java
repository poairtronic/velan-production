package com.velan.production.vendor.internal.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.integration.api.VendorReturnNotice;
import com.velan.production.vendor.api.domain.RmDcAttentionCode;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ExistingTrackerState;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.OpenManualDc;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ProductCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ResolutionContext;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.RevisionEvaluation;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.ScCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.StepCandidate;
import com.velan.production.vendor.internal.domain.RmDcLineResolver.VendorCandidate;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RmDcLineResolverTests {

    private static final Instant POST_CUTOVER = Instant.parse("2026-12-05T10:00:00Z");

    private static final UUID SC_2579_ID = UUID.fromString("10000000-0000-0000-0000-000000002579");
    private static final UUID SC_2580_ID = UUID.fromString("10000000-0000-0000-0000-000000002580");
    private static final UUID SC_MANUAL_ID = UUID.fromString("10000000-0000-0000-0000-000000000100");
    private static final UUID SC_CANCEL_ID = UUID.fromString("10000000-0000-0000-0000-000000000999");

    private static final UUID PROD_FLANGE_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID PROD_SPINDLE_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID PROD_SRG_HM_ID = UUID.fromString("20000000-0000-0000-0000-000000000003");
    private static final UUID PROD_SRG_LM_ID = UUID.fromString("20000000-0000-0000-0000-000000000004");

    private static final UUID STEP_FLANGE_HT_ID = UUID.fromString("30000000-0000-0000-0000-000000000001");
    private static final UUID STEP_FLANGE_PL_ID = UUID.fromString("30000000-0000-0000-0000-000000000002");
    private static final UUID STEP_SPINDLE_GR_ID = UUID.fromString("30000000-0000-0000-0000-000000000003");
    private static final UUID STEP_SPINDLE_HT_ID = UUID.fromString("30000000-0000-0000-0000-000000000004");

    private static final UUID VEND_HT_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");
    private static final UUID VEND_GR_ID = UUID.fromString("40000000-0000-0000-0000-000000000002");
    private static final UUID VEND_PL_ID = UUID.fromString("40000000-0000-0000-0000-000000000003");

    private final RmDcLineResolver resolver = new RmDcLineResolver();

    private ResolutionContext baseContext(List<OpenManualDc> openManualDcs) {
        return new ResolutionContext(
                List.of(
                        new ScCandidate(SC_2579_ID, "rm-sc-2579", "SC-2579", false),
                        new ScCandidate(SC_2580_ID, "3a7e1f2c-8b4d-4d9a-9c12-100000000002", "SC-2580", false),
                        new ScCandidate(SC_MANUAL_ID, null, "SC-MANUAL-100", false),
                        new ScCandidate(SC_CANCEL_ID, "rm-sc-cancelled", "SC-CANCEL-01", true)),
                List.of(
                        new ProductCandidate(PROD_FLANGE_ID, SC_2579_ID, "Flange", 4),
                        new ProductCandidate(PROD_SPINDLE_ID, SC_2579_ID, "Spindle", 8),
                        new ProductCandidate(PROD_SRG_HM_ID, SC_2580_ID, "SRG hm", 10),
                        new ProductCandidate(PROD_SRG_LM_ID, SC_2580_ID, "SRG lm", 10)),
                List.of(
                        new StepCandidate(STEP_FLANGE_HT_ID, PROD_FLANGE_ID, "Heat Treatment", true, 0),
                        new StepCandidate(STEP_FLANGE_PL_ID, PROD_FLANGE_ID, "Electroless Nickel Plating", false, 0),
                        new StepCandidate(STEP_SPINDLE_GR_ID, PROD_SPINDLE_ID, "Cylindrical Grinding", true, 0),
                        new StepCandidate(STEP_SPINDLE_HT_ID, PROD_SPINDLE_ID, "Heat Treatment", false, 0)),
                List.of(
                        new VendorCandidate(VEND_HT_ID, "VEND-HT-01", "Precision Heat Treaters"),
                        new VendorCandidate(VEND_GR_ID, "VEND-GR-02", "Apex Grinding Works"),
                        new VendorCandidate(VEND_PL_ID, "VEND-PL-03", "Bright Coat Plating")),
                openManualDcs);
    }

    private RmDcLine line(
            String rmDcId,
            String dcNumber,
            String rmScId,
            String scNumber,
            String lineKey,
            String product,
            String vendorCode,
            String vendorName,
            String process,
            int sent,
            int received,
            VendorDcStatus status) {
        return RmDcLine.from(
                new VendorReturnNotice(
                        rmDcId, dcNumber, rmScId, scNumber, lineKey, product,
                        vendorCode, vendorName, process, "HEAT-1", sent, received, status, POST_CUTOVER),
                "hash-1");
    }

    @Test
    void resolvesNotReceivedPartialAndFullFixtures() {
        ResolutionContext ctx = baseContext(List.of());

        RmDcResolution notReceived = resolver.resolve(
                line("rm-dc-101", "SDC/2026/0101", null, "SC-2579", "rm-item-2579-1",
                        "Flange", "VEND-HT-01", "Precision Heat Treaters", "Heat Treatment",
                        4, 0, VendorDcStatus.NOT_RECEIVED),
                ctx);
        assertTrue(notReceived.resolved());
        assertEquals(SC_2579_ID, notReceived.scId());
        assertEquals(PROD_FLANGE_ID, notReceived.scProductId());
        assertEquals(STEP_FLANGE_HT_ID, notReceived.snapshotStepId());
        assertEquals(VEND_HT_ID, notReceived.vendorId());
        assertFalse(notReceived.vendorAutoCreateNeeded());
        assertFalse(notReceived.capacityConflict());

        RmDcResolution partial = resolver.resolve(
                line("rm-dc-102", "SDC/2026/0102", null, "SC-2579", "rm-item-2579-2",
                        "Spindle", "VEND-GR-02", "Apex Grinding Works", "Cylindrical Grinding",
                        8, 5, VendorDcStatus.PARTIAL),
                ctx);
        assertTrue(partial.resolved());
        assertEquals(PROD_SPINDLE_ID, partial.scProductId());
        assertEquals(STEP_SPINDLE_GR_ID, partial.snapshotStepId());

        RmDcResolution full = resolver.resolve(
                line("rm-dc-103", "SDC/2026/0103", null, "SC-2579", "rm-item-2579-1",
                        "Flange", "VEND-PL-03", "Bright Coat Plating", "Electroless Nickel Plating",
                        4, 4, VendorDcStatus.RECEIVED),
                ctx);
        assertTrue(full.resolved());
        assertEquals(STEP_FLANGE_PL_ID, full.snapshotStepId());
        assertEquals(VEND_PL_ID, full.vendorId());
    }

    @Test
    void resolvesMultiLineDcIndependently() {
        ResolutionContext ctx = baseContext(List.of());

        RmDcResolution line1 = resolver.resolve(
                line("rm-dc-201", "SDC/2026/0201", "rm-sc-2579", "SC-2579", "rm-dc-line-201-1",
                        "Flange", "VEND-HT-01", "Precision Heat Treaters", "Heat Treatment",
                        4, 2, VendorDcStatus.PARTIAL),
                ctx);
        RmDcResolution line2 = resolver.resolve(
                line("rm-dc-201", "SDC/2026/0201", "rm-sc-2579", "SC-2579", "rm-dc-line-201-2",
                        "Spindle", "VEND-HT-01", "Precision Heat Treaters", "Heat Treatment",
                        8, 0, VendorDcStatus.NOT_RECEIVED),
                ctx);

        assertTrue(line1.resolved());
        assertTrue(line2.resolved());
        assertEquals(PROD_FLANGE_ID, line1.scProductId());
        assertEquals(PROD_SPINDLE_ID, line2.scProductId());
        assertEquals(STEP_SPINDLE_HT_ID, line2.snapshotStepId());
    }

    @Test
    void detectsSetItemRequiringPmSplit() {
        RmDcResolution res = resolver.resolve(
                line("rm-dc-202", "SDC/2026/0202", "3a7e1f2c-8b4d-4d9a-9c12-100000000002", "SC-2580",
                        "rm-dc-line-202-1", "SRG", "VEND-HT-01", "Precision Heat Treaters",
                        "Heat Treatment", 10, 4, VendorDcStatus.PARTIAL),
                baseContext(List.of()));

        assertFalse(res.resolved());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_SET_SPLIT_REQUIRED), res.reasonCodes());
    }

    @Test
    void marksUnknownVendorForAutoCreation() {
        RmDcResolution res = resolver.resolve(
                line("rm-dc-203", "SDC/2026/0203", "rm-sc-2579", "SC-2579",
                        "rm-dc-line-203-1", "Flange", "VEND-NEW-99", "New Star Surface Tech",
                        "Heat Treatment", 2, 0, VendorDcStatus.NOT_RECEIVED),
                baseContext(List.of()));

        assertTrue(res.resolved());
        assertNull(res.vendorId());
        assertTrue(res.vendorAutoCreateNeeded());
    }

    @Test
    void raisesUnknownScWhenNotFound() {
        RmDcResolution res = resolver.resolve(
                line("rm-dc-204", "SDC/2026/0204", "rm-sc-missing-999", "SC-9999",
                        "rm-dc-line-204-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                        "Heat Treatment", 4, 0, VendorDcStatus.NOT_RECEIVED),
                baseContext(List.of()));

        assertFalse(res.resolved());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_SC_UNKNOWN), res.reasonCodes());
    }

    @Test
    void raisesNonRmMatchWhenSizeCardNoMatchesManualScOnly() {
        RmDcResolution res = resolver.resolve(
                line("rm-dc-205", "SDC/2026/0205", null, "SC-MANUAL-100",
                        "rm-dc-line-205-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                        "Heat Treatment", 3, 0, VendorDcStatus.NOT_RECEIVED),
                baseContext(List.of()));

        assertFalse(res.resolved());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_SC_MATCH_NON_RM), res.reasonCodes());
    }

    @Test
    void raisesCancelledScWithoutCreatingTracker() {
        RmDcResolution res = resolver.resolve(
                line("rm-dc-206", "SDC/2026/0206", "rm-sc-cancelled", "SC-CANCEL-01",
                        "rm-dc-line-206-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                        "Heat Treatment", 4, 0, VendorDcStatus.NOT_RECEIVED),
                baseContext(List.of()));

        assertFalse(res.resolved());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_SC_CANCELLED), res.reasonCodes());
    }

    @Test
    void detectsDuplicateOpenManualDc() {
        ResolutionContext ctx = baseContext(List.of(
                new OpenManualDc(UUID.randomUUID(), PROD_FLANGE_ID, STEP_FLANGE_HT_ID, VEND_HT_ID, "MAN-DC-001")));

        RmDcResolution res = resolver.resolve(
                line("rm-dc-207", "MAN-DC-001", "rm-sc-2579", "SC-2579",
                        "rm-dc-line-207-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                        "Heat Treatment", 4, 0, VendorDcStatus.NOT_RECEIVED),
                ctx);

        assertFalse(res.resolved());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_DUPLICATES_MANUAL), res.reasonCodes());
    }

    @Test
    void flagsReceivedExceedsSentOnNewLineAndRevision() {
        RmDcLine overReceived = line(
                "rm-dc-208", "SDC/2026/0208", "rm-sc-2579", "SC-2579",
                "rm-dc-line-208-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                "Heat Treatment", 4, 6, VendorDcStatus.RECEIVED);

        RmDcResolution newRes = resolver.resolve(overReceived, baseContext(List.of()));
        assertFalse(newRes.resolved());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_RECEIVED_EXCEEDS_SENT), newRes.reasonCodes());

        RevisionEvaluation rev = resolver.evaluateRevision(
                new ExistingTrackerState(4, 0, 0, VendorDcStatus.NOT_RECEIVED), overReceived);
        assertFalse(rev.applyUpdate());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_RECEIVED_EXCEEDS_SENT), rev.flags());
    }

    @Test
    void flagsStatusRegressedAndPreservesExistingState() {
        RmDcLine regressed = line(
                "rm-dc-209", "SDC/2026/0209", "rm-sc-2579", "SC-2579",
                "rm-dc-line-209-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                "Heat Treatment", 4, 1, VendorDcStatus.PARTIAL);

        RevisionEvaluation rev = resolver.evaluateRevision(
                new ExistingTrackerState(4, 0, 4, VendorDcStatus.RECEIVED), regressed);

        assertFalse(rev.applyUpdate());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_STATUS_REGRESSED), rev.flags());
        assertEquals(VendorDcStatus.RECEIVED, rev.nextRmReturnStatus());
        assertEquals(4, rev.nextRmReceivedQty());
    }

    @Test
    void flagsQtyDroppingBelowTaggedAndNeverUntags() {
        RmDcLine reduced = line(
                "rm-dc-211", "SDC/2026/0211", "rm-sc-2579", "SC-2579",
                "rm-dc-line-211-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                "Heat Treatment", 2, 2, VendorDcStatus.RECEIVED);

        RevisionEvaluation rev = resolver.evaluateRevision(
                new ExistingTrackerState(4, 3, 3, VendorDcStatus.PARTIAL), reduced);

        assertFalse(rev.applyUpdate());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_QTY_BELOW_TAGGED), rev.flags());
        assertEquals(4, rev.nextQuantitySent());
        assertEquals(3, rev.nextRmReceivedQty());
    }

    @Test
    void appliesValidRevisionBeforeOrAfterTagging() {
        RmDcLine updated = line(
                "rm-dc-212", "SDC/2026/0212", "rm-sc-2579", "SC-2579",
                "rm-dc-line-212-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                "Heat Treatment", 6, 4, VendorDcStatus.PARTIAL);

        RevisionEvaluation rev = resolver.evaluateRevision(
                new ExistingTrackerState(4, 2, 2, VendorDcStatus.PARTIAL), updated);

        assertTrue(rev.applyUpdate());
        assertTrue(rev.flags().isEmpty());
        assertEquals(6, rev.nextQuantitySent());
        assertEquals(4, rev.nextRmReceivedQty());
        assertEquals(VendorDcStatus.PARTIAL, rev.nextRmReturnStatus());
    }

    @Test
    void resolvesSoleUnresolvedStepFallbackAndFlagsAmbiguousSteps() {
        RmDcResolution fallback = resolver.resolve(
                line("rm-dc-213", "SDC/2026/0213", "rm-sc-2579", "SC-2579",
                        "rm-dc-line-213-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                        "Custom Vendor Job", 4, 0, VendorDcStatus.NOT_RECEIVED),
                baseContext(List.of()));
        assertTrue(fallback.resolved());
        assertEquals(STEP_FLANGE_HT_ID, fallback.snapshotStepId());

        ResolutionContext ambiguousCtx = new ResolutionContext(
                List.of(new ScCandidate(SC_2579_ID, "rm-sc-2579", "SC-2579", false)),
                List.of(new ProductCandidate(PROD_FLANGE_ID, SC_2579_ID, "Flange", 4)),
                List.of(
                        new StepCandidate(STEP_FLANGE_HT_ID, PROD_FLANGE_ID, "Heat Treatment", true, 0),
                        new StepCandidate(STEP_FLANGE_PL_ID, PROD_FLANGE_ID, "Plating", true, 0)),
                List.of(new VendorCandidate(VEND_HT_ID, "VEND-HT-01", "Precision Heat Treaters")),
                List.of());

        RmDcResolution ambiguous = resolver.resolve(
                line("rm-dc-214", "SDC/2026/0214", "rm-sc-2579", "SC-2579",
                        "rm-dc-line-214-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                        "Custom Vendor Job", 4, 0, VendorDcStatus.NOT_RECEIVED),
                ambiguousCtx);
        assertFalse(ambiguous.resolved());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_STEP_AMBIGUOUS), ambiguous.reasonCodes());
    }

    @Test
    void flagsUnmatchedProductAndRecordsOverCapacityConflict() {
        RmDcResolution unmatched = resolver.resolve(
                line("rm-dc-215", "SDC/2026/0215", "rm-sc-2579", "SC-2579",
                        "rm-dc-line-215-1", "Unknown Widget", "VEND-HT-01", "Precision Heat Treaters",
                        "Heat Treatment", 4, 0, VendorDcStatus.NOT_RECEIVED),
                baseContext(List.of()));
        assertFalse(unmatched.resolved());
        assertEquals(List.of(RmDcAttentionCode.RM_DC_PRODUCT_UNMATCHED), unmatched.reasonCodes());

        RmDcResolution overCapacity = resolver.resolve(
                line("rm-dc-216", "SDC/2026/0216", "rm-sc-2579", "SC-2579",
                        "rm-dc-line-216-1", "Flange", "VEND-HT-01", "Precision Heat Treaters",
                        "Heat Treatment", 6, 0, VendorDcStatus.NOT_RECEIVED),
                baseContext(List.of()));
        assertTrue(overCapacity.resolved());
        assertTrue(overCapacity.capacityConflict());
    }
}
