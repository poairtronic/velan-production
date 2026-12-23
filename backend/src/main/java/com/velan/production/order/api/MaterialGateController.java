package com.velan.production.order.api;

import com.velan.production.order.internal.application.MaterialStatusService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Material Gate", description = "RM material readiness status, manual override/revoke, and on-demand refresh")
public class MaterialGateController {

    private final MaterialStatusService service;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.context.ApplicationEventPublisher autoStartEventPublisher;

    public MaterialGateController(MaterialStatusService service) {
        this.service = service;
    }

    @PostMapping("/size-cards/{scId}/products/{scProductId}/material-issued")
    @PreAuthorize("@permissions.has('MATERIAL_ISSUED_SET_MANUAL')")
    @Operation(summary = "Manually mark material issued for a Size Card product (and shared rm_item_id halves)")
    public MaterialOverrideResponse manualOverride(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody MaterialReasonRequest request) {
        MaterialOverrideResponse response = service.manualOverride(scId, scProductId, request, idempotencyKey);
        if (autoStartEventPublisher != null) {
            autoStartEventPublisher.publishEvent(
                    new com.velan.production.order.internal.application.AutoStartProductionService.AutoStartSizeCardRequestedEvent(scId));
        }
        return response;
    }

    @PostMapping("/size-cards/{scId}/products/{scProductId}/material-issued/revoke")
    @PreAuthorize("@permissions.has('MATERIAL_ISSUED_SET_MANUAL')")
    @Operation(summary = "Revoke a manual material-issued override before any operation starts (T03R)")
    public MaterialOverrideResponse revokeManualOverride(
            @PathVariable UUID scId,
            @PathVariable UUID scProductId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody MaterialReasonRequest request) {
        return service.revokeManualOverride(scId, scProductId, request, idempotencyKey);
    }

    @PostMapping("/size-cards/{scId}/material-status/refresh")
    @PreAuthorize("@permissions.has('MATERIAL_ISSUED_SET_MANUAL')")
    @Operation(summary = "On-demand RM material-issues refresh for one Size Card")
    public MaterialRefreshResponse refreshFromRm(@PathVariable UUID scId) {
        MaterialRefreshResponse response = service.refreshFromRm(scId);
        if (autoStartEventPublisher != null) {
            autoStartEventPublisher.publishEvent(
                    new com.velan.production.order.internal.application.AutoStartProductionService.AutoStartSizeCardRequestedEvent(scId));
        }
        return response;
    }

    @GetMapping("/size-cards/{scId}/material-status")
    @PreAuthorize("@permissions.has('RM_MATERIAL_STATUS_VIEW')")
    @Operation(summary = "Get per-product material readiness status and piece gate counts for a Size Card")
    public MaterialStatusResponse getMaterialStatus(@PathVariable UUID scId) {
        return service.getMaterialStatus(scId);
    }
}
