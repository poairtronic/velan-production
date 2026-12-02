package com.velan.production.order.api;

import com.velan.production.order.internal.application.RmOnDemandImportService;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Order - RM Intake & On-Demand Import",
        description = "PM and Admin visibility into RM SC baseline/registry status and on-demand import")
@RestController
@RequestMapping("/api/v1/rm-intake")
public class RmIntakeController {

    private final RmOnDemandImportService service;

    public RmIntakeController(RmOnDemandImportService service) {
        this.service = service;
    }

    @Operation(summary = "Get RM SC intake baseline status, config, and registry/attention summary counts")
    @GetMapping("/status")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public RmIntakeStatusResponse getStatus() {
        return service.getIntakeStatus();
    }

    @Operation(summary = "List RM Size Cards available for on-demand import (baseline and active non-imported)")
    @GetMapping("/available")
    @PreAuthorize("@permissions.has('INTEGRATION_STATUS_VIEW')")
    public PageQuery.PageResult<RmAvailableScSummaryResponse> listAvailable(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String rmStatus,
            @RequestParam(required = false) Boolean isBaseline) {
        return service.listAvailable(page, size, sort, q, rmStatus, isBaseline);
    }

    @Operation(summary = "Import one eligible unimported RM Size Card on-demand into DRAFT_INTAKE")
    @PostMapping("/available/{rmScId}/import")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@permissions.has('SC_RM_IMPORT')")
    public SizeCardDetailResponse importByRmScId(
            @PathVariable String rmScId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.importByRmScId(rmScId, actor);
    }
}
