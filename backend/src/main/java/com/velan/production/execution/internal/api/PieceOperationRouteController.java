package com.velan.production.execution.internal.api;

import com.velan.production.execution.internal.application.PieceOperationRouteService;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@Tag(name = "Execution - Piece Operation Routing", description = "Phase 52.2 per-piece-operation In-House vs Vendor routing")
@RestController
@RequestMapping("/api/v1/pm/piece-operations")
public class PieceOperationRouteController {

    private final PieceOperationRouteService routeService;

    public PieceOperationRouteController(PieceOperationRouteService routeService) {
        this.routeService = routeService;
    }

    @Operation(summary = "Set IN_HOUSE or VENDOR route for a piece operation")
    @PostMapping("/{id}/route")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    public void setRoute(
            @PathVariable UUID id,
            @RequestBody SetRouteRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new ValidationException("Request body is required");
        }
        routeService.setRoute(id, request.routeType(), actor != null ? actor.userId() : null);
    }

    public record SetRouteRequest(String routeType) {
    }
}
