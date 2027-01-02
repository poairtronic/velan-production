package com.velan.production.execution.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ReleaseWorkResponse(
        LocalDate releaseDate,
        int totalReleasedPieces,
        int entriesProcessed,
        List<ReleasedItem> items) {

    public record ReleasedItem(
            UUID sourceEntryId,
            UUID targetEntryId,
            int releasedQuantity,
            int remainingUnreleasedQuantity,
            boolean merged,
            boolean partial) {}
}
