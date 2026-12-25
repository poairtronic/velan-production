package com.velan.production.quality.api;

import com.velan.production.quality.internal.application.QcClaimReleaseService;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Map;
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
@RequestMapping("/api/v1/qc/piece-operations")
@Tag(name = "QC Execution", description = "QC sheet open, measurement grid, and inspection submit (Phase 26)")
public class QcExecutionController {

    private final QcExecutionService service;
    private final QcClaimReleaseService claimReleaseService;

    public QcExecutionController(QcExecutionService service, QcClaimReleaseService claimReleaseService) {
        this.service = service;
        this.claimReleaseService = claimReleaseService;
    }

    @PostMapping("/open")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE')")
    @Operation(summary = "Open QC inspection sheet for QC_PENDING (or kind QC READY) piece operations (idempotent)")
    public OpenQcPieceOperationsResponse open(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody OpenQcPieceOperationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.open(request, idempotencyKey, actor);
    }

    @GetMapping("/grid")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Read QC measurement grid showing read-only operator values and QC draft values")
    public QcGridResponse getGrid(
            @RequestParam("scProductId") UUID scProductId,
            @RequestParam("snapshotStepId") UUID snapshotStepId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.getGrid(scProductId, snapshotStepId, actor);
    }

    @PutMapping("/grid")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE')")
    @Operation(summary = "Bulk save draft QC values with optimistic locking per piece operation")
    public SaveQcGridResponse saveGrid(
            @Valid @RequestBody SaveQcGridRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.saveGrid(request, actor);
    }

    @PostMapping("/grid/apply-to-all")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE')")
    @Operation(summary = "Copy draft QC values from one piece operation to target QC_IN_PROGRESS piece operations")
    public SaveQcGridResponse applyToAll(
            @Valid @RequestBody ApplyToAllQcRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.applyToAll(request, actor);
    }

    @PostMapping(value = "/{pieceOperationId}/parameters/{stepParameterId}/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE')")
    @Operation(summary = "Upload a PNG/JPEG signature or image for a QC measurement draft cell")
    public QcValueFileUploadResponse uploadValueFile(
            @PathVariable UUID pieceOperationId,
            @PathVariable UUID stepParameterId,
            @RequestParam("scProductId") UUID scProductId,
            @RequestParam("snapshotStepId") UUID snapshotStepId,
            @RequestParam("version") long version,
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.uploadValueFile(
                scProductId, snapshotStepId, pieceOperationId, stepParameterId, version, file, actor);
    }

    @PostMapping("/review")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE')")
    @Operation(summary = "Double-check QC measurements before submit (read-only)")
    public ReviewQcPieceOperationsResponse review(
            @Valid @RequestBody ReviewQcPieceOperationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.review(request, actor);
    }

    @PostMapping("/submit")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE')")
    @Operation(summary = "Submit QC inspection decisions (PASSED/FAILED) with server-derived verdict (idempotent)")
    public SubmitQcPieceOperationsResponse submit(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SubmitQcPieceOperationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.submit(request, idempotencyKey, actor);
    }

    @GetMapping("/eligible-users")
    @PreAuthorize("@permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "List active QC users assigned to a section")
    public Map<String, Object> eligibleUsers(@RequestParam("sectionId") UUID sectionId) {
        return Map.of("users", service.listEligibleQcUsers(sectionId));
    }

    @PutMapping("/assign")
    @PreAuthorize("@permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Assign or clear QC-pending in-house/QC piece operations to a QC user (does not restrict section QC)")
    public Map<String, Object> assign(
            @Valid @RequestBody AssignQcPieceOperationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.assign(request, actor);
    }

    @PostMapping("/release")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Release claimed QC_IN_PROGRESS piece operations (idempotent)", description = "Releases QC_IN_PROGRESS claims (self-release by qc_started_by with QC_MEASUREMENTS_WRITE, or supervisor release with PLANNING_MANAGE), deletes DRAFT measurement values, resets qc_inspections to SCHEDULED, and restores READY (QC), QC_PENDING (IN_HOUSE / RM VENDOR), or PENDING (MANUAL VENDOR). Requires Idempotency-Key and reason > 10 characters.")
    public ReleaseQcPieceOperationsResponse release(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ReleaseQcPieceOperationsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return claimReleaseService.release(request, idempotencyKey, actor);
    }
}
