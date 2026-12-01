package com.velan.production.integration.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Normalized material issue status per SC product line from RM.
 * {@code issued} is true when {@code totalIssuedQty > 0}; exact quantities are exposed for Phase 22.
 */
public record MaterialIssueNotice(
        String rmScId,
        String scNumber,
        String rmItemId,
        String productName,
        boolean issued,
        BigDecimal totalIssuedQty,
        BigDecimal requestedQty,
        String issueRef,
        Instant issuedAt) {

    public MaterialIssueNotice {
        if (scNumber == null || scNumber.isBlank()) {
            throw new IllegalArgumentException("scNumber must not be blank");
        }
        if (productName == null || productName.isBlank()) {
            throw new IllegalArgumentException("productName must not be blank");
        }
        Objects.requireNonNull(totalIssuedQty, "totalIssuedQty must not be null");
        Objects.requireNonNull(requestedQty, "requestedQty must not be null");
        if (totalIssuedQty.signum() < 0) {
            throw new IllegalArgumentException("totalIssuedQty must not be negative");
        }
        if (requestedQty.signum() < 0) {
            throw new IllegalArgumentException("requestedQty must not be negative");
        }
        boolean expectedIssued = totalIssuedQty.signum() > 0;
        if (issued != expectedIssued) {
            throw new IllegalArgumentException("issued must equal (totalIssuedQty > 0)");
        }
    }
}
