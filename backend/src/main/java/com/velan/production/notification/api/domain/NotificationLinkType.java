package com.velan.production.notification.api.domain;

/**
 * Canonical {@code link_type} values stored on {@code notifications.link_type}
 * and mapped to frontend routes in {@code frontend/src/features/notification/notificationLinks.ts}.
 */
public final class NotificationLinkType {

    /** Size Card details: {@code /orders/size-cards/details?scId=<linkTargetId>}. */
    public static final String SIZE_CARD = "SIZE_CARD";

    /**
     * QC / Piece operation: {@code /quality/qc-queue/operation?scProductId=<meta>&snapshotStepId=<meta>}
     * (falls back to {@code /orders/size-cards/details?scId=<meta>} or {@code /quality/qc-queue}).
     */
    public static final String PIECE_OPERATION = "PIECE_OPERATION";

    /** Reconciliation run: {@code /reconciliation?runId=<linkTargetId>}. */
    public static final String RECONCILIATION_RUN = "RECONCILIATION_RUN";

    /** Daily report: {@code /reports?reportDate=<meta.reportDate>}. */
    public static final String DAILY_REPORT = "DAILY_REPORT";

    /** Daily priority assignment: {@code /execution/my-work/operation?entryId=<linkTargetId>}. */
    public static final String DAILY_PRIORITY = "DAILY_PRIORITY";

    /** Vendor DC tracking: {@code /vendor/dc-tracking}. */
    public static final String VENDOR_DC = "VENDOR_DC";

    /** Integrations admin console: {@code /admin/integrations}. */
    public static final String INTEGRATIONS = "INTEGRATIONS";

    private NotificationLinkType() {
    }
}
