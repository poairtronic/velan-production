package com.velan.production.quality.api;

import com.velan.production.shared.tolerance.domain.ToleranceFlag;
import java.util.List;
import java.util.UUID;

public record SaveQcGridResponse(
        UUID scProductId,
        UUID snapshotStepId,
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
