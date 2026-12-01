package com.velan.production.integration.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Normalized Size Card intake notice pulled from RM.
 * Customer fields are carried in the DTO/inbox only (order tables have no customer columns yet).
 */
public record SizeCardIntakeNotice(
        String rmScId,
        String poNumber,
        String sizeCardNo,
        String customerCode,
        String customerName,
        String drawingNumber,
        Integer revisionNumber,
        Instant submittedAt,
        List<SizeCardIntakeItem> items) {

    public SizeCardIntakeNotice {
        if (poNumber == null || poNumber.isBlank()) {
            throw new IllegalArgumentException("poNumber must not be blank");
        }
        if (sizeCardNo == null || sizeCardNo.isBlank()) {
            throw new IllegalArgumentException("sizeCardNo must not be blank");
        }
        if (revisionNumber != null && revisionNumber < 0) {
            throw new IllegalArgumentException("revisionNumber must not be negative");
        }
        items = items == null ? List.of() : List.copyOf(items);
    }

    public SizeCardIntakeNotice(String poNumber, String sizeCardNo, List<SizeCardIntakeItem> items) {
        this(null, poNumber, sizeCardNo, null, null, null, null, null, items);
    }

    public record SizeCardIntakeItem(
            String rmItemId,
            String partNumber,
            String partName,
            String productName,
            String material,
            String grade,
            String size,
            int quantity) {

        public SizeCardIntakeItem {
            Objects.requireNonNull(productName, "productName must not be null");
            if (productName.isBlank()) {
                throw new IllegalArgumentException("productName must not be blank");
            }
            if (quantity <= 0) {
                throw new IllegalArgumentException("quantity must be positive");
            }
        }

        public SizeCardIntakeItem(String productName, int quantity) {
            this(null, null, productName, productName, null, null, null, quantity);
        }
    }
}
