package com.velan.production.execution.api;

import com.velan.production.execution.internal.domain.ToleranceFlag;
import java.util.List;
import java.util.UUID;

public record SaveOperatorGridResponse(
        UUID entryId,
        int savedRowCount,
        int savedCellCount,
        List<SavedRowResult> rows) {

    public record SavedRowResult(
            UUID pieceOperationId,
            long version,
            List<SavedCellResult> cells) {
    }

    public record SavedCellResult(
            UUID stepParameterId,
            String result,
            ToleranceFlag toleranceFlag) {
    }
}
