package com.velan.production.reconciliation.internal.domain;

import java.util.Objects;

/**
 * Pure domain rule: an acknowledged item reopens only when its compared values change,
 * and a HIGH item is "new" only if it was not already seen with the same fingerprint.
 */
public final class ReconciliationReopenRule {

    private ReconciliationReopenRule() {
    }

    public static boolean shouldReopen(String acknowledgedValueHash, String currentValueHash) {
        Objects.requireNonNull(acknowledgedValueHash, "acknowledgedValueHash must not be null");
        Objects.requireNonNull(currentValueHash, "currentValueHash must not be null");
        return !acknowledgedValueHash.equals(currentValueHash);
    }

    public static boolean isNewHighItem(ReconciliationSeverity severity, boolean seenPreviously) {
        return severity == ReconciliationSeverity.HIGH && !seenPreviously;
    }
}
