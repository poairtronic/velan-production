package com.velan.production.order.internal.domain;

import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.error.ValidationException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable domain aggregate for {@code sc_headers}.
 */
public record SizeCardHeader(
        UUID id,
        String scNumber,
        UUID poId,
        IntakeSource source,
        ScStatus status,
        String rmScRef,
        String cancelReason,
        UUID cancelledBy,
        Instant cancelledAt,
        long version,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt) {

    public SizeCardHeader {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(scNumber, "scNumber must not be null");
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdBy, "createdBy must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (scNumber.isBlank()) {
            throw new ValidationException("SC number must not be blank");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version must be >= 0");
        }
        if (status == ScStatus.CANCELLED) {
            if (cancelReason == null || cancelReason.trim().length() < IntakeConstraints.CANCEL_REASON_MIN_LENGTH
                    || cancelledBy == null || cancelledAt == null) {
                throw new IllegalArgumentException("CANCELLED Size Card requires reason (> 10 chars), cancelledBy, and cancelledAt");
            }
        }
    }

    public static SizeCardHeader createManual(UUID id, String scNumber, UUID poId, UUID createdBy, Instant now) {
        String trimmed = scNumber == null ? "" : scNumber.trim();
        return new SizeCardHeader(
                id,
                trimmed,
                poId,
                IntakeSource.MANUAL,
                ScStatus.DRAFT_INTAKE,
                null,
                null,
                null,
                null,
                0L,
                createdBy,
                now,
                now);
    }

    public static SizeCardHeader createFromRm(
            UUID id, String scNumber, UUID poId, String rmScRef, UUID createdBy, Instant now) {
        String trimmed = scNumber == null ? "" : scNumber.trim();
        String trimmedRef = (rmScRef == null || rmScRef.isBlank()) ? null : rmScRef.trim();
        return new SizeCardHeader(
                id,
                trimmed,
                poId,
                IntakeSource.RM,
                ScStatus.DRAFT_INTAKE,
                trimmedRef,
                null,
                null,
                null,
                0L,
                createdBy,
                now,
                now);
    }

    public SizeCardHeader startProduction(Instant now) {
        if (status != ScStatus.DRAFT_INTAKE) {
            throw MasterDataErrors.businessRule("Only DRAFT_INTAKE Size Cards can start production");
        }
        return new SizeCardHeader(
                id,
                scNumber,
                poId,
                source,
                ScStatus.ACTIVE,
                rmScRef,
                cancelReason,
                cancelledBy,
                cancelledAt,
                version + 1,
                createdBy,
                createdAt,
                Objects.requireNonNull(now, "now must not be null"));
    }

    public SizeCardHeader cancel(String reason, UUID actorId, Instant now) {
        if (status == ScStatus.CANCELLED) {
            throw MasterDataErrors.businessRule("Size Card is already cancelled");
        }
        if (status == ScStatus.ARCHIVED) {
            throw MasterDataErrors.businessRule("Archived Size Card cannot be cancelled");
        }
        String trimmedReason = reason == null ? "" : reason.trim();
        if (trimmedReason.length() < IntakeConstraints.CANCEL_REASON_MIN_LENGTH) {
            throw new ValidationException("Cancellation reason must be longer than 10 characters");
        }
        return new SizeCardHeader(
                id,
                scNumber,
                poId,
                source,
                ScStatus.CANCELLED,
                rmScRef,
                trimmedReason,
                Objects.requireNonNull(actorId, "actorId must not be null"),
                Objects.requireNonNull(now, "now must not be null"),
                version + 1,
                createdBy,
                createdAt,
                now);
    }
}
