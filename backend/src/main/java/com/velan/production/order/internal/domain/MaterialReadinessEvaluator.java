package com.velan.production.order.internal.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Pure domain evaluator for RM vs. manual material readiness (Q22-2, Q22-4).
 */
public final class MaterialReadinessEvaluator {

    public record EvaluationResult(
            MaterialStatus status,
            MaterialSource source,
            boolean rmShowsLess) {
    }

    private MaterialReadinessEvaluator() {
    }

    public static EvaluationResult evaluate(
            BigDecimal requestedQty,
            BigDecimal totalIssuedQty,
            MaterialStatus currentStatus,
            MaterialSource currentSource) {
        Objects.requireNonNull(requestedQty, "requestedQty must not be null");
        Objects.requireNonNull(totalIssuedQty, "totalIssuedQty must not be null");
        if (requestedQty.signum() <= 0) {
            throw new IllegalArgumentException("requestedQty must be positive, got " + requestedQty);
        }
        if (totalIssuedQty.signum() < 0) {
            throw new IllegalArgumentException("totalIssuedQty must not be negative, got " + totalIssuedQty);
        }

        MaterialStatus rmStatus;
        if (totalIssuedQty.signum() <= 0) {
            rmStatus = MaterialStatus.NOT_ISSUED;
        } else if (totalIssuedQty.compareTo(requestedQty) < 0) {
            rmStatus = MaterialStatus.PARTIALLY_ISSUED;
        } else {
            rmStatus = MaterialStatus.ISSUED;
        }

        boolean rmShowsLess = currentStatus == MaterialStatus.ISSUED && rmStatus != MaterialStatus.ISSUED;
        if (currentStatus == MaterialStatus.ISSUED && currentSource == MaterialSource.MANUAL && rmShowsLess) {
            return new EvaluationResult(MaterialStatus.ISSUED, MaterialSource.MANUAL, true);
        }
        return new EvaluationResult(rmStatus, MaterialSource.RM, rmShowsLess);
    }
}
