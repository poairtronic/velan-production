package com.velan.production.integration.api;

import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Integration - RM Connector", description = "Admin and PM visibility into RM read connector syncs and inbox")
@RestController
@RequestMapping("/api/v1/admin/integrations/rm")
public class RmSyncAdminController {

    private final RmSyncAdminFacade facade;

    public RmSyncAdminController(RmSyncAdminFacade facade) {
        this.facade = facade;
    }

    @Operation(summary = "Get RM connector status, per-entity last success, failure counts, and schedule")
    @GetMapping("/status")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public RmStatusResponse getStatus() {
        return facade.getStatus();
    }

    @Operation(summary = "List paged RM sync runs newest first")
    @GetMapping("/runs")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public PageQuery.PageResult<RmSyncRunResponse> listRuns(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String triggerType,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to) {
        return facade.listRuns(page, size, entityType, status, triggerType, from, to);
    }

    @Operation(summary = "Get aggregate RM inbox counts by entity type and status (no payloads)")
    @GetMapping("/inbox/summary")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public RmInboxSummaryResponse getInboxSummary() {
        return facade.getInboxSummary();
    }

    @Operation(summary = "List paged RM inbox events with normalized payloads (Admin only)")
    @GetMapping("/inbox")
    @PreAuthorize("@permissions.has('INTEGRATION_SYNC_MANAGE')")
    public PageQuery.PageResult<RmInboxEventResponse> listInbox(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String externalRef) {
        return facade.listInbox(page, size, entityType, status, externalRef);
    }

    @Operation(summary = "Get RM inbox event detail including raw payload if retained (Admin only)")
    @GetMapping("/inbox/{id}")
    @PreAuthorize("@permissions.has('INTEGRATION_SYNC_MANAGE')")
    public RmInboxDetailResponse getInboxDetail(@PathVariable UUID id) {
        return facade.getInboxDetail(id);
    }

    @Operation(summary = "Trigger manual RM sync refresh (Admin only)")
    @PostMapping("/refresh")
    @PreAuthorize("@permissions.has('INTEGRATION_SYNC_MANAGE')")
    public ResponseEntity<RmRefreshResponse> refresh(
            @AuthenticationPrincipal AuthenticatedUser actor,
            @RequestBody(required = false) RmRefreshRequest request) {
        UUID actorId = actor != null ? actor.userId() : null;
        RmSyncAdminFacade.RmRefreshResult result = facade.triggerManualRefresh(actorId, request);
        HttpStatus httpStatus = result.completed() ? HttpStatus.OK : HttpStatus.CONFLICT;
        return ResponseEntity.status(httpStatus).body(result.response());
    }
}
