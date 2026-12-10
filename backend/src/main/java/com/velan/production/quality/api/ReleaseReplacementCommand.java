package com.velan.production.quality.api;

import com.velan.production.shared.error.ValidationException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Command to release 1 to 150 replacement pieces from {@code AWAITING_REPLACEMENT_RELEASE}
 * to {@code IN_PRODUCTION} (Q32-3, Q32-5).
 */
public record ReleaseReplacementCommand(
        List<UUID> pieceIds,
        String note) {

    public static final int MAX_BULK_PIECES = 150;
    public static final int MAX_NOTE_LENGTH = 500;

    public ReleaseReplacementCommand {
        if (pieceIds == null || pieceIds.isEmpty()) {
            throw new ValidationException("At least one replacement pieceId is required");
        }
        if (pieceIds.size() > MAX_BULK_PIECES) {
            throw new ValidationException("At most " + MAX_BULK_PIECES + " replacement pieces may be released at once");
        }
        Set<UUID> seen = new HashSet<>(pieceIds.size());
        for (UUID id : pieceIds) {
            if (id == null) {
                throw new ValidationException("pieceId must not be null");
            }
            if (!seen.add(id)) {
                throw new ValidationException("Duplicate pieceId in release request: " + id);
            }
        }
        pieceIds = List.copyOf(pieceIds);

        if (note != null) {
            String trimmed = note.trim();
            if (trimmed.length() > MAX_NOTE_LENGTH) {
                throw new ValidationException("Release note must not exceed " + MAX_NOTE_LENGTH + " characters");
            }
            note = trimmed.isEmpty() ? null : trimmed;
        }
    }
}
