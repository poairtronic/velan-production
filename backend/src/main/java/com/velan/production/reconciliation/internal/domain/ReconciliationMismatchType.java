package com.velan.production.reconciliation.internal.domain;

public enum ReconciliationMismatchType {
    ECR_DEAD_LETTER(ReconciliationSeverity.HIGH),
    ECR_AMBIGUOUS_TIMEOUT(ReconciliationSeverity.HIGH),
    SC_MISSING_IN_PRODUCTION(ReconciliationSeverity.HIGH),
    SC_MISSING_IN_RM(ReconciliationSeverity.HIGH),
    SC_QUANTITY_MISMATCH(ReconciliationSeverity.HIGH),
    VENDOR_DC_QTY_MISMATCH(ReconciliationSeverity.HIGH),

    MATERIAL_ISSUE_MISMATCH(ReconciliationSeverity.MEDIUM),
    ECR_PENDING_STALE(ReconciliationSeverity.MEDIUM),
    ECR_SENT_NO_REPORT(ReconciliationSeverity.MEDIUM),
    VENDOR_DC_UNLINKED(ReconciliationSeverity.MEDIUM),
    VENDOR_DC_STATUS_MISMATCH(ReconciliationSeverity.MEDIUM),

    SC_PENDING_REVISION(ReconciliationSeverity.LOW);

    private final ReconciliationSeverity defaultSeverity;

    ReconciliationMismatchType(ReconciliationSeverity defaultSeverity) {
        this.defaultSeverity = defaultSeverity;
    }

    public ReconciliationSeverity defaultSeverity() {
        return defaultSeverity;
    }
}
