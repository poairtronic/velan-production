package com.velan.production.vendor.internal.application;

import java.math.BigDecimal;

/**
 * Exact integer quantity parsing for RM payloads. Fractions are never silently rounded or floored.
 */
final class VendorQuantitySupport {

    private VendorQuantitySupport() {
    }

    static int requireWholeInt(BigDecimal value, String fieldName) {
        if (value == null) {
            throw new IllegalArgumentException("Missing required quantity for " + fieldName);
        }
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.scale() > 0) {
            throw new IllegalArgumentException(
                    "Fractional quantity " + value.toPlainString() + " for " + fieldName
                            + " rejected (never rounded or floored)");
        }
        return normalized.intValueExact();
    }

    static Integer requireWholeIntOrNull(BigDecimal value, String fieldName) {
        return value == null ? null : requireWholeInt(value, fieldName);
    }

    static int requireNonNegativeWholeInt(BigDecimal value, String fieldName) {
        int n = requireWholeInt(value, fieldName);
        if (n < 0) {
            throw new IllegalArgumentException(
                    "Negative quantity " + value.toPlainString() + " for " + fieldName + " rejected");
        }
        return n;
    }

    static Integer requireNonNegativeWholeIntOrNull(BigDecimal value, String fieldName) {
        return value == null ? null : requireNonNegativeWholeInt(value, fieldName);
    }
}
