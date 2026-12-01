package com.velan.production.order.internal.domain;

import com.velan.production.shared.error.ValidationException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable domain record for {@code sc_products}.
 */
public record SizeCardProduct(
        UUID id,
        UUID scId,
        UUID productId,
        int quantity,
        long version,
        Instant createdAt,
        Instant updatedAt) {

    public SizeCardProduct {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(scId, "scId must not be null");
        Objects.requireNonNull(productId, "productId must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (quantity < 1 || quantity > IntakeConstraints.MAX_PRODUCT_QUANTITY) {
            throw new ValidationException(
                    "Product quantity must be between 1 and " + IntakeConstraints.MAX_PRODUCT_QUANTITY);
        }
        if (version < 0) {
            throw new IllegalArgumentException("version must be >= 0");
        }
    }
}
