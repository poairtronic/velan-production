package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/worklists")
@Tag(name = "Worklists & PM Board", description = "Read-only operator worklist, QC worklist, and PM section board (Phase 24)")
public class WorklistController {

    private final WorklistService service;
    private final PermissionService permissions;

    public WorklistController(WorklistService service, PermissionService permissions) {
        this.service = service;
        this.permissions = permissions;
    }

    @GetMapping("/operator")
    @PreAuthorize("@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Get operator worklist (READY and OPENED piece operations of ACTIVE daily priority entries)")
    public OperatorWorklistResponse operatorWorklist(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) UUID operatorId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        boolean canManage = permissions.hasPermission(actor.userId(), "PLANNING_MANAGE");
        return service.operatorWorklist(date, operatorId, page, size, actor, canManage);
    }

    @GetMapping("/operator/active-entries")
    @PreAuthorize("@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Get logged-in operator's ACTIVE daily priority entries (any date) with linked unfinished pieces")
    public java.util.Map<String, Object> operatorActiveEntries(
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return java.util.Map.of("entries", service.operatorActiveEntries(actor));
    }

    @GetMapping("/sc-steps")
    @PreAuthorize("@permissions.has('PLANNING_VIEW') or @permissions.has('PLANNING_MANAGE') or @permissions.has('QC_MEASUREMENTS_WRITE')")
    @Operation(summary = "Get all operation steps of every product in a Size Card for Job Board")
    public java.util.Map<String, Object> scSteps(@RequestParam UUID scId) {
        return java.util.Map.of("steps", service.scSteps(scId));
    }

    @GetMapping("/qc")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Get QC worklist (QC_PENDING and QC_IN_PROGRESS operations in QC user's sections)")
    public QcWorklistResponse qcWorklist(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) UUID scId,
            @RequestParam(required = false) UUID scProductId,
            @RequestParam(required = false) UUID snapshotStepId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.qcWorklist(date, scId, scProductId, snapshotStepId, status, page, size, actor);
    }

    @GetMapping("/qc/summary")
    @PreAuthorize("@permissions.has('QC_MEASUREMENTS_WRITE') or @permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Get QC worklist summary grouped by SC, product, and operation step")
    public QcWorklistSummaryResponse qcSummary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.qcSummary(date, actor);
    }

    @GetMapping("/board/summary")
    @PreAuthorize("@permissions.has('PLANNING_MANAGE')")
    @Operation(summary = "Get S8 PM section board summary with date range and filters")
    public java.util.Map<String, Object> boardSummary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) String scNumber,
            @RequestParam(required = false) String poNumber,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID operationId) {
        return service.boardSummary(fromDate, toDate, sectionId, userId, vendorId, scNumber, poNumber, productId, operationId);
    }

    @GetMapping("/board")
    @PreAuthorize("@permissions.has('PLANNING_MANAGE') or @permissions.has('PLANNING_VIEW')")
    @Operation(summary = "Get PM section board summary per section and operation step")
    public PmSectionBoardResponse sectionBoard(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) UUID sectionId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        boolean canManage = permissions.hasPermission(actor.userId(), "PLANNING_MANAGE");
        return service.sectionBoard(date, sectionId, actor, canManage);
    }

    @GetMapping("/board/pieces")
    @PreAuthorize("@permissions.has('PLANNING_MANAGE') or @permissions.has('PLANNING_VIEW')")
    @Operation(summary = "Get on-demand paged piece list for the PM section board")
    public PmBoardPiecesResponse boardPieces(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) UUID sectionId,
            @RequestParam(required = false) UUID operationId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        boolean canManage = permissions.hasPermission(actor.userId(), "PLANNING_MANAGE");
        return service.boardPieces(date, sectionId, operationId, status, page, size, actor, canManage);
    }
}
