package com.velan.production.order.api;

import com.velan.production.order.internal.application.TolerancesReadService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Tolerances", description = "Read-only product and piece-operation tolerance specifications")
public class TolerancesReadController {

    private final TolerancesReadService service;

    public TolerancesReadController(TolerancesReadService service) {
        this.service = service;
    }

    @GetMapping("/size-cards/{scId}/products/{scProductId}/tolerances")
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    @Operation(summary = "Get product static and dynamic tolerances grouped by step")
    public ProductTolerancesResponse getProductTolerances(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId) {
        return service.getProductTolerances(scId, scProductId);
    }

    @GetMapping("/piece-operations/{pieceOperationId}/tolerances")
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    @Operation(summary = "Get tolerances for a piece operation's frozen step")
    public PieceOperationTolerancesResponse getPieceOperationTolerances(
            @PathVariable UUID pieceOperationId) {
        return service.getPieceOperationTolerances(pieceOperationId);
    }
}
