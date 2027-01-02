package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.DailyPriorityService;
import com.velan.production.execution.internal.application.WorkReleaseService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/daily-priority")
@Tag(name = "Assign Work & Daily Priority", description = "Two-step Work Release and daily priority list per operator")
public class DailyPriorityController {

    private final DailyPriorityService service;
    private final WorkReleaseService workReleaseService;
    private final PermissionService permissions;

    public DailyPriorityController(
            DailyPriorityService service,
            WorkReleaseService workReleaseService,
            PermissionService permissions) {
        this.service = service;
        this.workReleaseService = workReleaseService;
        this.permissions = permissions;
    }

    @GetMapping("/unreleased")
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "List unreleased in-house assignments with total count and oldest age")
    public UnreleasedWorkSummaryResponse listUnreleased(
            @RequestParam(required = false) UUID operatorId,
            @RequestParam(required = false) UUID sectionId) {
        return workReleaseService.listUnreleased(operatorId, sectionId);
    }

    @PostMapping("/release")
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "Release selected unreleased in-house jobs (full or partial qty) for today or future date")
    public ReleaseWorkResponse release(
            @Valid @RequestBody ReleaseWorkRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return workReleaseService.release(request, actor);
    }

    @PostMapping("/entries/{entryId}/pull-back")
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "Pull back a released entry to unreleased when no saved or draft values exist")
    public Map<String, Object> pullBack(
            @PathVariable UUID entryId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return workReleaseService.pullBack(entryId, actor);
    }

    @PostMapping("/entries")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "Retired (C3 Option A): use /api/v1/pm/waiting-queue/schedule")
    public DailyPriorityEntryResponse addEntry(
            @Valid @RequestBody AddDailyPriorityRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        throw new ConflictException(
                ErrorCode.ERR_CONFLICT,
                "Daily priority add-entry is retired. Schedule work from the Waiting Hall (/execution/waiting-queue).");
    }

    @PutMapping("/reorder")
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "Reorder all ACTIVE daily priority entries for one date and operator")
    public DailyPriorityListResponse reorder(
            @Valid @RequestBody ReorderDailyPriorityRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.reorder(request, actor);
    }

    @PostMapping("/entries/{entryId}/remove")
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "Remove an ACTIVE daily priority entry with mandatory reason before operation start")
    public DailyPriorityEntryResponse remove(
            @PathVariable UUID entryId,
            @Valid @RequestBody RemoveDailyPriorityRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.remove(entryId, request, actor);
    }

    @PostMapping("/entries/{entryId}/reassign")
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "Reassign an ACTIVE daily priority entry to another eligible operator")
    public DailyPriorityEntryResponse reassign(
            @PathVariable UUID entryId,
            @Valid @RequestBody ReassignDailyPriorityRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.reassign(entryId, request, actor);
    }

    @PostMapping("/reassign-from-inactive")
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "Bulk reassign all ACTIVE entries from an inactive operator to an active operator")
    public ReassignFromInactiveResponse reassignFromInactive(
            @Valid @RequestBody ReassignFromInactiveRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.reassignFromInactive(request, actor);
    }

    @PostMapping("/copy")
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "Retired (C3 Option A): use /api/v1/pm/waiting-queue/schedule")
    public CopyDailyPriorityResponse copy(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CopyDailyPriorityRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        throw new ConflictException(
                ErrorCode.ERR_CONFLICT,
                "Daily priority copy is retired. Schedule work from the Waiting Hall (/execution/waiting-queue).");
    }

    @GetMapping
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "List released daily priority entries by date and optional operator")
    public DailyPriorityListResponse list(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate priorityDate,
            @RequestParam(required = false) UUID operatorId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        boolean canManage = permissions.hasPermission(actor.userId(), "WORK_RELEASE")
                || permissions.hasPermission(actor.userId(), "PLANNING_MANAGE");
        return service.list(priorityDate, operatorId, actor, canManage);
    }

    @GetMapping("/candidates")
    @PreAuthorize("@permissions.has('WORK_RELEASE')")
    @Operation(summary = "List eligible and blocked product-line operation candidates for an operator and date")
    public List<DailyPriorityCandidateResponse> candidates(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate priorityDate,
            @RequestParam UUID operatorId) {
        return service.candidates(priorityDate, operatorId);
    }
}
