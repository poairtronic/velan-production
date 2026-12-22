package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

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

    @GetMapping("/drawings")
    @PreAuthorize("@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE') or @permissions.has('OPERATOR_MEASUREMENTS_WRITE')")
    @Operation(summary = "List product and SC drawings for a daily priority entry")
    public java.util.List<java.util.Map<String, Object>> drawings(@RequestParam UUID entryId) {
        return service.listDrawingsForEntry(entryId);
    }

    @GetMapping("/grid")
    @PreAuthorize("@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Read operator measurement grid for OPENED piece operations of own ACTIVE entry")
    public OperatorGridResponse getGrid(
            @RequestParam("entryId") UUID entryId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.getGrid(entryId, actor);
    }

    @PutMapping("/grid")
    @PreAuthorize("@permissions.has('OPERATOR_MEASUREMENTS_WRITE')")
    @Operation(summary = "Bulk save draft operator values with optimistic locking per piece operation")
    public SaveOperatorGridResponse saveGrid(
            @Valid @RequestBody SaveOperatorGridRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.saveGrid(request, actor);
    }

    @PostMapping("/grid/apply-to-all")
    @PreAuthorize("@permissions.has('OPERATOR_MEASUREMENTS_WRITE')")
    @Operation(summary = "Copy draft values from one piece operation to target OPENED piece operations")
    public SaveOperatorGridResponse applyToAll(
            @Valid @RequestBody ApplyToAllRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.applyToAll(request, actor);
    }

    @PostMapping(
            value = "/{pieceOperationId}/parameters/{stepParameterId}/file",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@permissions.has('OPERATOR_MEASUREMENTS_WRITE')")
    @Operation(summary = "Upload a PNG/JPEG signature or image for an operator value draft cell")
    public OperatorValueFileUploadResponse uploadValueFile(
            @PathVariable UUID pieceOperationId,
            @PathVariable UUID stepParameterId,
            @RequestParam("entryId") UUID entryId,
            @RequestParam("version") long version,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.uploadValueFile(entryId, pieceOperationId, stepParameterId, version, file, actor);
    }

    @PostMapping("/review")
    @PreAuthorize("@permissions.has('OPERATOR_MEASUREMENTS_WRITE') or @permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Double-check completeness and tolerance flags for OPENED piece operations (read-only)")
    public ReviewPieceOperationsResponse review(
            @Valid @RequestBody ReviewPieceOperationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.review(request, actor);
    }

    @PostMapping("/submit")
    @PreAuthorize("@permissions.has('OPERATOR_MEASUREMENTS_WRITE')")
    @Operation(summary = "Submit complete OPENED piece operations to QC_PENDING (idempotent)")
    public SubmitPieceOperationsResponse submit(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SubmitPieceOperationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.submit(request, idempotencyKey, actor);
    }
}
