package com.velan.production.shared.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.velan.production.shared.persistence.StageClassification.DraftProductInput;
import com.velan.production.shared.persistence.StageClassification.PieceStageInput;
import com.velan.production.shared.persistence.StageClassification.Stage;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class StageClassificationTests {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 2);
    private static final LocalDate TOMORROW = LocalDate.of(2027, 1, 3);
    private static final LocalDate YESTERDAY = LocalDate.of(2027, 1, 1);

    @Test
    void draft_products_split_between_waiting_rm_and_design_pending() {
        assertEquals(Stage.WAITING_RM, StageClassification.classifyDraftProduct(new DraftProductInput(false, "NOT_ISSUED", false)));
        assertEquals(Stage.WAITING_RM, StageClassification.classifyDraftProduct(new DraftProductInput(false, null, false)));
        assertEquals(Stage.DESIGN_PENDING, StageClassification.classifyDraftProduct(new DraftProductInput(false, "ISSUED", false)));
        assertEquals(Stage.DESIGN_PENDING, StageClassification.classifyDraftProduct(new DraftProductInput(true, "NOT_ISSUED", false)));
        assertEquals(Stage.CANCELLED, StageClassification.classifyDraftProduct(new DraftProductInput(false, "NOT_ISSUED", true)));
    }

    @Test
    void in_house_assignment_release_and_execution_stages() {
        assertEquals(Stage.WAITING_RM, classify("AWAITING_MATERIAL", true, "WAITING", "IN_HOUSE", false, false, null, null, false, false));
        assertEquals(Stage.WAITING, classify("IN_PRODUCTION", true, "READY", "IN_HOUSE", false, false, null, null, false, false));
        assertEquals(Stage.ASSIGNED, classify("IN_PRODUCTION", true, "READY", "IN_HOUSE", true, false, TODAY, null, false, false));
        assertEquals(Stage.SCHEDULED, classify("IN_PRODUCTION", true, "READY", "IN_HOUSE", true, true, TOMORROW, null, false, false));
        assertEquals(Stage.TODAY, classify("IN_PRODUCTION", true, "READY", "IN_HOUSE", true, true, TODAY, null, false, false));
        assertEquals(Stage.TODAY, classify("IN_PRODUCTION", true, "READY", "IN_HOUSE", true, true, YESTERDAY, null, false, false));
        assertEquals(Stage.IN_PROGRESS, classify("IN_PRODUCTION", true, "OPENED", "IN_HOUSE", true, true, TODAY, null, false, false));
        assertEquals(Stage.QC_PENDING, classify("IN_PRODUCTION", true, "QC_PENDING", "IN_HOUSE", true, true, TODAY, null, false, false));
        assertEquals(Stage.QC_IN_PROGRESS, classify("IN_PRODUCTION", true, "QC_IN_PROGRESS", "IN_HOUSE", true, true, TODAY, null, false, false));
    }

    @Test
    void qc_failed_clears_after_extra_op_rework_or_rejection() {
        // Pending PM decision -> QC Failed
        assertEquals(Stage.QC_FAILED, classify("ON_HOLD_QC_FAILED", true, "FAILED", "IN_HOUSE", false, false, null, null, false, false));
        assertEquals(Stage.QC_FAILED, classify("IN_PRODUCTION", true, "FAILED", "IN_HOUSE", false, false, null, null, false, false));
        // After Extra Op or Rework, an old FAILED op must NOT keep piece in QC Failed
        assertEquals(Stage.WAITING, classify("IN_PRODUCTION_EXTRA_PROCESS", true, "FAILED", "IN_HOUSE", false, false, null, null, false, false));
        assertEquals(Stage.WAITING, classify("IN_PRODUCTION_REWORK", true, "FAILED", "IN_HOUSE", false, false, null, null, false, false));
        // Rejection / remake / cancelled
        assertEquals(Stage.REJECTED_WAITING_RM, classify("AWAITING_REPLACEMENT_RELEASE", true, "READY", "IN_HOUSE", false, false, null, null, false, false));
        assertEquals(Stage.REJECTED, classify("REJECTED", false, null, "IN_HOUSE", false, false, null, null, false, false));
        assertEquals(Stage.REJECTED, classify("SCRAPPED", false, null, "IN_HOUSE", false, false, null, null, false, false));
        assertEquals(Stage.CANCELLED, classify("CANCELLED", true, "READY", "IN_HOUSE", false, false, null, null, false, false));
    }

    @Test
    void vendor_route_per_piece_never_falls_through() {
        // Returned piece shows Vendor QC Pending even when mark is PARTIALLY_RETURNED
        assertEquals(Stage.VENDOR_QC_PENDING, classify("IN_PRODUCTION", true, "QC_PENDING", "VENDOR", false, false, null, "PARTIALLY_RETURNED", false, false));
        assertEquals(Stage.VENDOR_QC_IN_PROGRESS, classify("IN_PRODUCTION", true, "QC_IN_PROGRESS", "VENDOR", false, false, null, "PARTIALLY_RETURNED", false, false));
        assertEquals(Stage.AT_VENDOR, classify("IN_PRODUCTION", true, "READY", "VENDOR", false, false, null, "AT_VENDOR", false, false));
        assertEquals(Stage.AT_VENDOR, classify("IN_PRODUCTION", true, "READY", "VENDOR", false, false, null, "PARTIALLY_RETURNED", false, false));
        assertEquals(Stage.VENDOR_PENDING, classify("IN_PRODUCTION", true, "READY", "VENDOR", false, false, null, "WAITING_FOR_DC", false, false));
        assertEquals(Stage.VENDOR_PENDING, classify("IN_PRODUCTION", true, "READY", "VENDOR", false, false, null, null, false, false));
        // Unexpected combination falls back safely to VENDOR_PENDING
        assertEquals(Stage.VENDOR_PENDING, classify("IN_PRODUCTION", true, "UNKNOWN_STATUS", "VENDOR", false, false, null, "UNKNOWN_VM", false, false));
    }

    @Test
    void delivered_takes_precedence_over_packed_and_completed() {
        assertEquals(Stage.COMPLETED, classify("COMPLETED", false, null, "IN_HOUSE", false, false, null, null, false, false));
        assertEquals(Stage.PACKED, classify("COMPLETED", false, null, "IN_HOUSE", false, false, null, null, true, false));
        assertEquals(Stage.DELIVERED, classify("COMPLETED", false, null, "IN_HOUSE", false, false, null, null, false, true));
        assertEquals(Stage.DELIVERED, classify("COMPLETED", false, null, "IN_HOUSE", false, false, null, null, true, true));
    }

    private static Stage classify(
            String pieceStatus,
            boolean hasCurrOp,
            String opStatus,
            String route,
            boolean hasPriority,
            boolean released,
            LocalDate priorityDate,
            String vmStatus,
            boolean packed,
            boolean scDelivered) {
        return StageClassification.classifyPiece(new PieceStageInput(
                pieceStatus, hasCurrOp, opStatus, route,
                hasPriority, released, priorityDate, vmStatus,
                packed, scDelivered, TODAY));
    }
}
