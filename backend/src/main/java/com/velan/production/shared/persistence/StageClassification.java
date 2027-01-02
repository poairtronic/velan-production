package com.velan.production.shared.persistence;

import java.time.LocalDate;
import java.util.Set;

/**
 * Single canonical stage classifier shared by SC Stage and Piece Traceability.
 * Uses exact display names with zero role words.
 */
public final class StageClassification {

    public static final Set<String> TERMINAL_OP_STATUSES = Set.of(
            "PASSED",
            "CONCESSION_ACCEPTED",
            "BYPASSED",
            "RESOLVED_BY_EXTRA",
            "RESOLVED_BY_RETURN",
            "COMPLETED");

    public static final String TERMINAL_OP_SQL =
            "('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'RESOLVED_BY_EXTRA', 'RESOLVED_BY_RETURN', 'COMPLETED')";

    public static final String CURR_OP_ORDER_SQL = """
            CASE WHEN ao.op_status = 'FAILED' THEN 0 ELSE 1 END,
            ao.step_order ASC,
            ao.is_extra_process ASC
            """;

    public enum Stage {
        WAITING_RM("WAITING_RM", "Waiting RM"),
        DESIGN_PENDING("DESIGN_PENDING", "Design Pending"),
        WAITING("WAITING", "Waiting"),
        ASSIGNED("ASSIGNED", "Assigned"),
        SCHEDULED("SCHEDULED", "Scheduled"),
        TODAY("TODAY", "Today"),
        IN_PROGRESS("IN_PROGRESS", "In Progress"),
        QC_PENDING("QC_PENDING", "QC Pending"),
        QC_IN_PROGRESS("QC_IN_PROGRESS", "QC In Progress"),
        QC_DONE("QC_DONE", "QC Done"),
        QC_FAILED("QC_FAILED", "QC Failed"),
        REJECTED_WAITING_RM("REJECTED_WAITING_RM", "Rejected – Waiting RM"),
        REJECTED("REJECTED", "Rejected"),
        VENDOR_PENDING("VENDOR_PENDING", "Vendor Pending"),
        AT_VENDOR("AT_VENDOR", "At Vendor"),
        VENDOR_QC_PENDING("VENDOR_QC_PENDING", "Vendor QC Pending"),
        VENDOR_QC_IN_PROGRESS("VENDOR_QC_IN_PROGRESS", "Vendor QC In Progress"),
        COMPLETED("COMPLETED", "Completed"),
        PACKED("PACKED", "Packed"),
        DELIVERED("DELIVERED", "Delivered"),
        CANCELLED("CANCELLED", "Cancelled");

        private final String key;
        private final String label;

        Stage(String key, String label) {
            this.key = key;
            this.label = label;
        }

        public String key() {
            return key;
        }

        public String label() {
            return label;
        }

        public static Stage fromKeyOrNull(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            String upper = raw.trim().toUpperCase();
            for (Stage s : values()) {
                if (s.key.equals(upper)) {
                    return s;
                }
            }
            return null;
        }
    }

    public record PieceStageInput(
            String pieceStatus,
            boolean hasCurrentOp,
            String currentOpStatus,
            String effectiveRoute,
            boolean hasPriorityEntry,
            boolean priorityReleased,
            LocalDate priorityDate,
            String vendorMarkStatus,
            boolean productPacked,
            boolean scAllDelivered,
            LocalDate todayIst,
            boolean hasOpenRmRework,
            boolean hasOpenRmReworkDc) {
        public PieceStageInput(
                String pieceStatus,
                boolean hasCurrentOp,
                String currentOpStatus,
                String effectiveRoute,
                boolean hasPriorityEntry,
                boolean priorityReleased,
                LocalDate priorityDate,
                String vendorMarkStatus,
                boolean productPacked,
                boolean scAllDelivered,
                LocalDate todayIst) {
            this(
                    pieceStatus,
                    hasCurrentOp,
                    currentOpStatus,
                    effectiveRoute,
                    hasPriorityEntry,
                    priorityReleased,
                    priorityDate,
                    vendorMarkStatus,
                    productPacked,
                    scAllDelivered,
                    todayIst,
                    false,
                    false);
        }
    }

    public record DraftProductInput(
            boolean isStock,
            String materialStatus,
            boolean scCancelled) {}

    private StageClassification() {}

    /**
     * Draft products (no pieces generated yet).
     */
    public static Stage classifyDraftProduct(DraftProductInput in) {
        if (in.scCancelled()) {
            return Stage.CANCELLED;
        }
        boolean rmNotIssued = !in.isStock()
                && (in.materialStatus() == null || "NOT_ISSUED".equalsIgnoreCase(in.materialStatus()));
        return rmNotIssued ? Stage.WAITING_RM : Stage.DESIGN_PENDING;
    }

    /**
     * Classifies a single piece into exactly ONE stage.
     */
    public static Stage classifyPiece(PieceStageInput in) {
        String pStatus = norm(in.pieceStatus());
        String opStatus = norm(in.currentOpStatus());
        String route = norm(in.effectiveRoute());
        String vmStatus = norm(in.vendorMarkStatus());
        boolean isVendor = "VENDOR".equals(route);

        if ("CANCELLED".equals(pStatus)) {
            return Stage.CANCELLED;
        }
        if ("AWAITING_REPLACEMENT_RELEASE".equals(pStatus)) {
            return Stage.REJECTED_WAITING_RM;
        }
        if ("REJECTED".equals(pStatus) || "SCRAPPED".equals(pStatus)) {
            return Stage.REJECTED;
        }
        if ("AWAITING_MATERIAL".equals(pStatus)) {
            return Stage.WAITING_RM;
        }
        // RM-mode failed piece with an open rework cycle stays in vendor flow:
        // Vendor Pending until rework DC is raised, then At Vendor.
        if (isVendor && "FAILED".equals(opStatus) && in.hasOpenRmRework()) {
            return in.hasOpenRmReworkDc() ? Stage.AT_VENDOR : Stage.VENDOR_PENDING;
        }
        if ("ON_HOLD_QC_FAILED".equals(pStatus)) {
            return Stage.QC_FAILED;
        }
        if ("COMPLETED".equals(pStatus) || !in.hasCurrentOp()) {
            if (in.scAllDelivered()) {
                return Stage.DELIVERED;
            }
            return in.productPacked() ? Stage.PACKED : Stage.COMPLETED;
        }

        // QC Failed ONLY while PM decision is pending (not after extra op / rework / concession)
        if ("FAILED".equals(opStatus)
                && !"IN_PRODUCTION_EXTRA_PROCESS".equals(pStatus)
                && !"IN_PRODUCTION_REWORK".equals(pStatus)) {
            return Stage.QC_FAILED;
        }

        // Vendor route: per-piece statuses (never fall through)
        if (isVendor) {
            if ("QC_IN_PROGRESS".equals(opStatus)) {
                return Stage.VENDOR_QC_IN_PROGRESS;
            }
            if ("QC_PENDING".equals(opStatus)) {
                return Stage.VENDOR_QC_PENDING;
            }
            if ("AT_VENDOR".equals(vmStatus) || "PARTIALLY_RETURNED".equals(vmStatus)) {
                return Stage.AT_VENDOR;
            }
            // Covers vmStatus == null, WAITING_FOR_DC, RETURNED (before QC), CANCELLED, or unexpected values
            return Stage.VENDOR_PENDING;
        }

        // In-house / QC route
        if ("QC_IN_PROGRESS".equals(opStatus)) {
            return Stage.QC_IN_PROGRESS;
        }
        if ("QC_PENDING".equals(opStatus)) {
            return Stage.QC_PENDING;
        }
        if ("OPENED".equals(opStatus) || "IN_PROGRESS".equals(opStatus)) {
            return Stage.IN_PROGRESS;
        }
        if (in.hasPriorityEntry()) {
            if (!in.priorityReleased()) {
                return Stage.ASSIGNED;
            }
            if (in.priorityDate() != null && in.todayIst() != null && in.priorityDate().isAfter(in.todayIst())) {
                return Stage.SCHEDULED;
            }
            return Stage.TODAY;
        }
        return Stage.WAITING;
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toUpperCase();
    }
}
