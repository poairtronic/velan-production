package com.velan.production.order.internal.domain;

/**
 * Domain constants for the Phase 22 material-issued gate.
 */
public final class MaterialGateConstants {

    /**
     * Minimum trimmed character length for manual override and revoke reasons (Q22-3, Q22-7: > 10 chars).
     */
    public static final int MIN_REASON_LENGTH = 11;

    private MaterialGateConstants() {
    }
}
