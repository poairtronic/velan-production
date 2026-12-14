package com.velan.production.order.api;

import com.velan.production.shared.persistence.PageQuery;
import java.util.UUID;

/**
 * Public read port for piece drill-down (used by dashboard).
 */
public interface PieceReadPort {

    PageQuery.PageResult<PieceSummaryResponse> listProductPieces(
            UUID scId,
            UUID scProductId,
            String status,
            Integer serialNo,
            Integer page,
            Integer size);
}
