package com.velan.production.reconciliation.internal.application;

import com.velan.production.reconciliation.internal.domain.ReconciliationMismatchType;
import com.velan.production.reconciliation.internal.domain.ReconciliationSeverity;
import java.util.Map;

public record ReconciliationFinding(
        ReconciliationMismatchType mismatchType,
        ReconciliationSeverity severity,
        String fingerprint,
        String valueHash,
        String entityRef,
        String summary,
        Map<String, Object> detail) {
}
