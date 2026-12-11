package com.velan.production.execution.internal.domain.operationcontrol;

import com.velan.production.shared.error.ValidationException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class OperationControlValidator {

    public static final int MIN_REASON_LENGTH_EXCLUSIVE = 10;
    public static final int MAX_BULK_ITEMS = 150;

    private OperationControlValidator() {
    }

    public static String requireValidReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() <= MIN_REASON_LENGTH_EXCLUSIVE) {
            throw new ValidationException(
                    "Reason must be longer than " + MIN_REASON_LENGTH_EXCLUSIVE + " characters");
        }
        return trimmed;
    }

    public static void validateBypass(BypassCommand command) {
        if (command == null) {
            throw new ValidationException("BypassCommand must not be null");
        }
        requireValidReason(command.reason());
        validatePieceOrProductStepScope(
                command.pieceOperationIds(),
                command.scProductId(),
                command.snapshotStepId(),
                "pieceOperationIds");
    }

    public static void validateReopen(ReopenCommand command) {
        if (command == null) {
            throw new ValidationException("ReopenCommand must not be null");
        }
        requireValidReason(command.reason());
        validatePieceOrProductStepScope(
                command.pieceOperationIds(),
                command.scProductId(),
                command.snapshotStepId(),
                "pieceOperationIds");
    }

    public static void validateAdd(AddOperationCommand command) {
        if (command == null) {
            throw new ValidationException("AddOperationCommand must not be null");
        }
        requireValidReason(command.reason());
        if (command.masterOperationId() == null) {
            throw new ValidationException("masterOperationId is required");
        }
        if (command.insertAtStepOrder() < 1) {
            throw new ValidationException("insertAtStepOrder must be >= 1");
        }
        boolean hasPieces = command.pieceIds() != null && !command.pieceIds().isEmpty();
        boolean hasProduct = command.scProductId() != null;
        if (hasPieces == hasProduct) {
            throw new ValidationException(
                    "Exactly one scope is required: pieceIds (1-" + MAX_BULK_ITEMS + ") or scProductId");
        }
        if (hasPieces) {
            validateDistinctNonNullIds(command.pieceIds(), "pieceIds", MAX_BULK_ITEMS);
        }
    }

    public static void validateResequence(ResequenceCommand command) {
        if (command == null) {
            throw new ValidationException("ResequenceCommand must not be null");
        }
        requireValidReason(command.reason());
        if (command.scProductId() == null) {
            throw new ValidationException("scProductId is required for resequence");
        }
        validateDistinctNonNullIds(command.orderedStepIds(), "orderedStepIds", MAX_BULK_ITEMS);
    }

    private static void validatePieceOrProductStepScope(
            List<UUID> pieceOpIds,
            UUID scProductId,
            UUID snapshotStepId,
            String listFieldName) {
        boolean hasPieceOps = pieceOpIds != null && !pieceOpIds.isEmpty();
        boolean hasProductScope = scProductId != null || snapshotStepId != null;
        if (hasPieceOps == hasProductScope) {
            throw new ValidationException(
                    "Exactly one scope is required: " + listFieldName + " (1-" + MAX_BULK_ITEMS
                            + ") or (scProductId, snapshotStepId)");
        }
        if (hasPieceOps) {
            validateDistinctNonNullIds(pieceOpIds, listFieldName, MAX_BULK_ITEMS);
        } else if (scProductId == null || snapshotStepId == null) {
            throw new ValidationException("Both scProductId and snapshotStepId are required for product-line scope");
        }
    }

    private static void validateDistinctNonNullIds(List<UUID> ids, String fieldName, int maxSize) {
        if (ids == null || ids.isEmpty()) {
            throw new ValidationException(fieldName + " must not be empty");
        }
        if (ids.size() > maxSize) {
            throw new ValidationException(fieldName + " must contain at most " + maxSize + " items");
        }
        Set<UUID> seen = new HashSet<>(ids.size());
        for (UUID id : ids) {
            if (id == null) {
                throw new ValidationException(fieldName + " must not contain null IDs");
            }
            if (!seen.add(id)) {
                throw new ValidationException("Duplicate ID in " + fieldName + ": " + id);
            }
        }
    }
}
