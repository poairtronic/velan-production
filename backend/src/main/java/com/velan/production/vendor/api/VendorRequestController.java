package com.velan.production.vendor.api;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ServiceUnavailableException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.vendor.internal.application.VendorRequestService;
import com.velan.production.vendor.internal.application.VendorReturnQcService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/vendor-requests")
@Tag(name = "Vendor DC Requests", description = "D2 Send and Link configuration, live RM vendors, verification toggle, and retry")
public class VendorRequestController {

    private final VendorRequestService service;
    private final VendorReturnQcService returnQcService;

    public VendorRequestController(VendorRequestService service, VendorReturnQcService returnQcService) {
        this.service = service;
        this.returnQcService = returnQcService;
    }

    @GetMapping("/config")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get vendor request flags and global Production QC ON/OFF switch")
    public VendorRequestConfigResponse getConfig(@AuthenticationPrincipal AuthenticatedUser actor) {
        boolean isAdmin = actor != null && actor.roles() != null && actor.roles().contains("ADMIN");
        String qcMode = service.getQcModeSetting();
        return new VendorRequestConfigResponse(
                service.isVendorRequestEnabled(),
                "RM".equals(qcMode),
                isAdmin,
                service.isReturnQcEnabled(),
                service.isV2Enabled(),
                qcMode,
                "PRODUCTION".equals(qcMode));
    }

    @GetMapping("/rm-vendors")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE') or @permissions.has('VENDOR_TRACKING_VIEW')")
    @Operation(summary = "Fetch live vendor list from RM /api/integration/vendors")
    public List<RmVendorDto> listRmVendors() {
        if (!service.isVendorRequestEnabled()) {
            throw new ConflictException(ErrorCode.ERR_CONFLICT, "VENDOR_REQUEST_ENABLED is off");
        }
        IntegrationResult<List<RmVendorDto>> result = service.listRmVendors();
        if (!result.isAvailable()) {
            throw new ServiceUnavailableException(
                    "Failed to load vendors from RM: " + result.message());
        }
        return result.data();
    }

    @PutMapping("/settings")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Admin-only ON/OFF switch (ON = PRODUCTION, OFF = RM)")
    public Map<String, Object> updateSettings(
            @RequestBody UpdateSettingsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new ValidationException("Request body is required");
        }
        UUID actorId = actor != null ? actor.userId() : null;
        String targetMode;
        if (request.productionQcEnabled() != null) {
            targetMode = request.productionQcEnabled() ? "PRODUCTION" : "RM";
        } else if (request.qcMode() != null && !request.qcMode().isBlank()) {
            targetMode = request.qcMode();
        } else {
            throw new ValidationException("productionQcEnabled (or qcMode PRODUCTION/RM) is required");
        }
        String mode = service.updateQcModeSetting(targetMode, actorId);
        return Map.of(
                "productionQcEnabled", "PRODUCTION".equals(mode),
                "qcMode", mode);
    }

    @PostMapping("/{markId}/retry")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    @Operation(summary = "Retry a failed RM vendor DC request send")
    public Map<String, Object> retry(@PathVariable UUID markId) {
        service.retryFailedSend(markId);
        return Map.of("markId", markId, "sendStatus", "PENDING");
    }

    @GetMapping("/anomalies")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "List return qty anomalies, poll errors, and verdict send conflicts/failures for Admin review")
    public List<VendorReturnQcService.AnomalyItem> listAnomalies() {
        return returnQcService.listAnomalies();
    }

    @PostMapping("/{markId}/retry-verdict")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Retry a failed Production QC verdict send")
    public Map<String, Object> retryVerdict(@PathVariable UUID markId) {
        returnQcService.retryFailedVerdictSend(markId);
        return Map.of("markId", markId, "verdictSendStatus", "PENDING");
    }

    @GetMapping("/single-mixed-batches")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "List OFF / RM mode mixed pass+reject RM QC batches held for Admin serial selection")
    public List<VendorReturnQcService.SingleMixedBatchItem> listSingleMixedBatches() {
        return returnQcService.listSingleMixedBatches();
    }

    @PostMapping("/{markId}/resolve-single-batch")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Resolve a held OFF / RM mode mixed RM QC batch by selecting failed serial(s)")
    public VendorReturnQcService.SingleMixedBatchResolveResponse resolveSingleMixedBatch(
            @PathVariable UUID markId,
            @RequestBody ResolveSingleBatchRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null || request.failedPieceOperationIds() == null) {
            throw new ValidationException("failedPieceOperationIds is required");
        }
        return returnQcService.resolveSingleMixedBatch(
                markId,
                request.dcItemId(),
                request.failedPieceOperationIds(),
                request.reason(),
                actor != null ? actor.userId() : null);
    }

    @PostMapping("/check-assignment")
    @PreAuthorize("hasAnyRole('ADMIN', 'PM')")
    @Operation(summary = "S2 pre-assignment check: blocks when no unrouted pieces remain for step and returns unlinked matching RM DCs")
    public List<VendorRequestService.AssignmentCheckResult> checkAssignment(
            @RequestBody CheckAssignmentRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            return List.of();
        }
        return service.checkAssignment(request.items());
    }

    @PostMapping("/use-existing-dc")
    @PreAuthorize("hasAnyRole('ADMIN', 'PM')")
    @Operation(summary = "S2 'Use this DC': creates request in RM and links it to an existing unlinked RM Type 1 DC line (PM/Admin)")
    public VendorRequestService.UseExistingDcResult useExistingDc(
            @RequestBody VendorRequestService.UseExistingDcCommand request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.useExistingDc(request, actor != null ? actor.userId() : null);
    }

    @PostMapping("/{markId}/link-dc-item")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Admin-only manual link of an unlinked RM Type 1 DC line to an existing Production vendor mark request")
    public Map<String, Object> linkDcItem(
            @PathVariable UUID markId,
            @RequestBody LinkDcItemRequest request) {
        if (request == null || request.dcItemId() == null || request.dcItemId().isBlank()) {
            throw new ValidationException("dcItemId is required");
        }
        return service.linkDcItemToExistingMark(markId, request.dcItemId());
    }

    @GetMapping("/rework-cycles")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE') or @permissions.has('VENDOR_TRACKING_VIEW') or hasRole('ADMIN')")
    @Operation(summary = "List V4 vendor rework cycles with hidden reworkRef, rework DC, return, and QC status")
    public List<VendorReturnQcService.ReworkCycleItem> listReworkCycles() {
        return returnQcService.listReworkCycles();
    }

    @GetMapping("/rm-rework-items")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE') or @permissions.has('VENDOR_TRACKING_VIEW') or hasRole('ADMIN')")
    @Operation(summary = "S3 C4 read-only RM rework view when Production QC switch is OFF (no Production QC actions)")
    public List<VendorReturnQcService.RmReworkItem> listRmReworkItems() {
        return returnQcService.listRmReworkItems();
    }

    public record VendorRequestConfigResponse(
            boolean enabled,
            boolean singleVerification,
            boolean canEditSettings,
            boolean returnQcEnabled,
            boolean v2Enabled,
            String qcMode,
            boolean productionQcEnabled) {
    }

    public record UpdateSettingsRequest(Boolean productionQcEnabled, String qcMode) {
    }

    public record ResolveSingleBatchRequest(List<UUID> failedPieceOperationIds, String reason, String dcItemId) {
    }

    public record CheckAssignmentRequest(List<VendorRequestService.AssignmentCheckInput> items) {
    }

    public record LinkDcItemRequest(String dcItemId) {
    }
}
