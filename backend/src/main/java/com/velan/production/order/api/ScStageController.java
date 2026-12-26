package com.velan.production.order.api;

import com.velan.production.order.api.ScStageDtos.ScProductStageHistoryResponse;
import com.velan.production.order.api.ScStageDtos.ScStagePageResponse;
import com.velan.production.order.internal.application.ScStageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Orders - SC Stage", description = "Product-level stage and QC progression tracking for Size Cards (no PO number)")
@RestController
@RequestMapping("/api/v1/sc-stages")
public class ScStageController {

    private final ScStageService service;

    public ScStageController(ScStageService service) {
        this.service = service;
    }

    @Operation(summary = "List individual SC product line items with previous/current stage, QC stage, qty, and moved timestamp")
    @GetMapping
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public ScStagePageResponse list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String stageStatus,
            @RequestParam(required = false) String scStatus,
            @RequestParam(required = false) String stage,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return service.listStages(q, stageStatus, scStatus, stage, page, size);
    }

    @Operation(summary = "Get step-by-step stage and QC progression history for an SC product line item")
    @GetMapping("/{scProductId}/history")
    @PreAuthorize("@permissions.has('SC_STATUS_VIEW')")
    public ScProductStageHistoryResponse history(@PathVariable UUID scProductId) {
        return service.getProductStageHistory(scProductId);
    }
}
