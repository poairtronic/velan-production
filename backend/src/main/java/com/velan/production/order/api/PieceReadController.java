package com.velan.production.order.api;

import com.velan.production.order.internal.application.PieceReadService;
import com.velan.production.shared.persistence.PageQuery;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class PieceReadController {

    private final PieceReadService service;

    public PieceReadController(PieceReadService service) {
        this.service = service;
    }

    @GetMapping("/size-cards/{scId}/products/{scProductId}/pieces")
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public PageQuery.PageResult<PieceSummaryResponse> listProductPieces(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer serialNo,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.listProductPieces(scId, scProductId, status, serialNo, page, size);
    }

    @GetMapping("/pieces/{pieceId}")
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public PieceDetailResponse getPieceDetail(@PathVariable UUID pieceId) {
        return service.getPieceDetail(pieceId);
    }

    @GetMapping("/size-cards/{scId}/pieces/summary")
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public SizeCardPiecesSummaryResponse getSizeCardPiecesSummary(@PathVariable UUID scId) {
        return service.getSizeCardPiecesSummary(scId);
    }
}
