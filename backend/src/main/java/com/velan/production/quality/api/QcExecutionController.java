package com.velan.production.quality.api;

import com.velan.production.quality.internal.application.QcExecutionService;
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
@RequestMapping("/api/v1/qc/piece-operations")
@Tag(name = "QC Execution", description = "QC sheet open, measurement grid, and inspection submit (Phase 26)")
public class QcExecutionController {

    private final QcExecutionService service;

    public QcExecutionController(QcExecutionService service) {
        this.service = service;
    }

    @PostMapping("/open")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE')")
    @Operation(summary = "Open QC inspection sheet for QC_PENDING piece operations (idempotent)")
    public OpenQcPieceOperationsResponse open(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody OpenQcPieceOperationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.open(request, idempotencyKey, actor);
    }
}
