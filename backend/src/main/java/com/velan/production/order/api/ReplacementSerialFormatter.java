package com.velan.production.order.api;

import com.velan.production.order.internal.domain.PieceSerialFormatter;

/**
 * Public API bridge for formatting replacement piece serial labels across module boundaries.
 */
public final class ReplacementSerialFormatter {

    private ReplacementSerialFormatter() {
    }

    public static String formatReplacement(String currentSerialLabel, int lineageDepth) {
        return PieceSerialFormatter.formatReplacement(currentSerialLabel, lineageDepth);
    }
}
