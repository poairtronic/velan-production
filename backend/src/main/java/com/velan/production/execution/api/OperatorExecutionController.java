package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/piece-operations")
@Tag(name = "Operator Execution", description = "Operator tolerance sheet open, grid save, and submit (Phase 25)")
public class OperatorExecutionController {

    private final OperatorExecutionService service;

    public OperatorExecutionController(OperatorExecutionService service) {
        this.service = service;
    }

    @PostMapping("/open")
    @PreAuthorize("@permissions.has('OPERATOR_MEASUREMENTS_WRITE')")
    @Operation(summary = "Open tolerance sheet for READY piece operations (idempotent, auto-assigns operation machine)")
    public OpenPieceOperationsResponse open(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody OpenPieceOperationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.open(request, idempotencyKey, actor);
    }
}
