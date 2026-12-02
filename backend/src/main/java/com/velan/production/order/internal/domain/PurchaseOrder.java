package com.velan.production.order.internal.domain;

import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable domain aggregate for {@code purchase_orders}.
 */
public record PurchaseOrder(
        UUID id,
        String poNumber,
        IntakeSource source,
        String rmPoRef,
        PurchaseOrderStatus status,
        String cancelReason,
        UUID cancelledBy,
        Instant cancelledAt,
        long version,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt) {

    public PurchaseOrder {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(poNumber, "poNumber must not be null");
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdBy, "createdBy must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (poNumber.isBlank()) {
            throw new ValidationException("PO number must not be blank");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version must be >= 0");
        }
        if (status == PurchaseOrderStatus.ACTIVE) {
            if (cancelReason != null || cancelledBy != null || cancelledAt != null) {
                throw new IllegalArgumentException("ACTIVE purchase order must not have cancellation metadata");
            }
        } else if (status == PurchaseOrderStatus.CANCELLED) {
            if (cancelReason == null || cancelReason.trim().length() < IntakeConstraints.CANCEL_REASON_MIN_LENGTH
                    || cancelledBy == null || cancelledAt == null) {
                throw new IllegalArgumentException("CANCELLED purchase order requires reason (> 10 chars), cancelledBy, and cancelledAt");
            }
        }
    }

    public static PurchaseOrder createManual(UUID id, String poNumber, UUID createdBy, Instant now) {
        String trimmed = poNumber == null ? "" : poNumber.trim();
        return new PurchaseOrder(
                id,
                trimmed,
                IntakeSource.MANUAL,
                null,
                PurchaseOrderStatus.ACTIVE,
                null,
                null,
                null,
                0L,
                createdBy,
                now,
                now);
    }

    public static PurchaseOrder createFromRm(
            UUID id, String poNumber, String rmPoRef, UUID createdBy, Instant now) {
        String trimmed = poNumber == null ? "" : poNumber.trim();
        String trimmedRef = (rmPoRef == null || rmPoRef.isBlank()) ? null : rmPoRef.trim();
        return new PurchaseOrder(
                id,
                trimmed,
                IntakeSource.RM,
                trimmedRef,
                PurchaseOrderStatus.ACTIVE,
                null,
                null,
                null,
                0L,
                createdBy,
                now,
                now);
    }

    public PurchaseOrder cancel(String reason, UUID actorId, Instant now) {
        if (status == PurchaseOrderStatus.CANCELLED) {
            throw MasterDataErrors.businessRule("Purchase order is already cancelled");
        }
        String trimmedReason = reason == null ? "" : reason.trim();
        if (trimmedReason.length() < IntakeConstraints.CANCEL_REASON_MIN_LENGTH) {
            throw new ValidationException("Cancellation reason must be longer than 10 characters");
        }
        return new PurchaseOrder(
                id,
                poNumber,
                source,
                rmPoRef,
                PurchaseOrderStatus.CANCELLED,
                trimmedReason,
                Objects.requireNonNull(actorId, "actorId must not be null"),
                Objects.requireNonNull(now, "now must not be null"),
                version + 1,
                createdBy,
                createdAt,
                now);
    }
}
