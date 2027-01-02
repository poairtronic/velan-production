package com.velan.production.execution.internal.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Domain model for a PM daily priority entry targeting one product-line operation for one operator on a given date.
 */
public record DailyPriorityEntry(
        UUID id,
        UUID scId,
        UUID scProductId,
        UUID snapshotStepId,
        UUID operationId,
        UUID operatorId,
        LocalDate priorityDate,
        int priorityRank,
        Integer targetQuantity,
        String pmNote,
        DailyPriorityStatus status,
        String removalReason,
        UUID removedBy,
        Instant removedAt,
        String closedReason,
        Instant closedAt,
        UUID createdBy,
        UUID updatedBy,
        long version,
        Instant createdAt,
        Instant updatedAt,
        boolean isReleased,
        UUID releasedBy,
        Instant releasedAt) {

    public DailyPriorityEntry(
            UUID id,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID operationId,
            UUID operatorId,
            LocalDate priorityDate,
            int priorityRank,
            Integer targetQuantity,
            String pmNote,
            DailyPriorityStatus status,
            String removalReason,
            UUID removedBy,
            Instant removedAt,
            String closedReason,
            Instant closedAt,
            UUID createdBy,
            UUID updatedBy,
            long version,
            Instant createdAt,
            Instant updatedAt) {
        this(
                id, scId, scProductId, snapshotStepId, operationId, operatorId,
                priorityDate, priorityRank, targetQuantity, pmNote, status,
                removalReason, removedBy, removedAt, closedReason, closedAt,
                createdBy, updatedBy, version, createdAt, updatedAt,
                true, createdBy, createdAt);
    }

    public static final int MAX_PM_NOTE_LENGTH = 200;
    public static final int MIN_REMOVAL_REASON_TRIMMED_LENGTH = 11;

    public DailyPriorityEntry {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(scId, "scId must not be null");
        Objects.requireNonNull(scProductId, "scProductId must not be null");
        Objects.requireNonNull(snapshotStepId, "snapshotStepId must not be null");
        Objects.requireNonNull(operationId, "operationId must not be null");
        Objects.requireNonNull(operatorId, "operatorId must not be null");
        Objects.requireNonNull(priorityDate, "priorityDate must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdBy, "createdBy must not be null");

        validateRank(priorityRank);
        validateTargetQuantity(targetQuantity);
        validatePmNote(pmNote);

        if (status == DailyPriorityStatus.REMOVED) {
            validateRemovalReason(removalReason);
            Objects.requireNonNull(removedBy, "removedBy must not be null when status is REMOVED");
            Objects.requireNonNull(removedAt, "removedAt must not be null when status is REMOVED");
        } else if (removedBy != null || removedAt != null || removalReason != null) {
            throw new IllegalArgumentException("Removal fields must be null unless status is REMOVED");
        }

        if (status == DailyPriorityStatus.AUTO_CLOSED) {
            validateClosedReason(closedReason);
            Objects.requireNonNull(closedAt, "closedAt must not be null when status is AUTO_CLOSED");
        } else if (closedAt != null || closedReason != null) {
            throw new IllegalArgumentException("Auto-close fields must be null unless status is AUTO_CLOSED");
        }
    }

    public static void validateRank(int priorityRank) {
        if (priorityRank < 1) {
            throw new IllegalArgumentException("priorityRank must be >= 1");
        }
    }

    public static void validateTargetQuantity(Integer targetQuantity) {
        if (targetQuantity != null && targetQuantity <= 0) {
            throw new IllegalArgumentException("targetQuantity must be > 0 when provided");
        }
    }

    public static void validatePmNote(String pmNote) {
        if (pmNote != null && pmNote.length() > MAX_PM_NOTE_LENGTH) {
            throw new IllegalArgumentException("pmNote length must be <= " + MAX_PM_NOTE_LENGTH);
        }
    }

    public static void validateRemovalReason(String removalReason) {
        if (removalReason == null || removalReason.trim().length() < MIN_REMOVAL_REASON_TRIMMED_LENGTH) {
            throw new IllegalArgumentException("removalReason must have more than 10 non-whitespace characters");
        }
    }

    public static void validateClosedReason(String closedReason) {
        if (closedReason == null || closedReason.trim().isEmpty()) {
            throw new IllegalArgumentException("closedReason must not be blank when status is AUTO_CLOSED");
        }
    }
}
