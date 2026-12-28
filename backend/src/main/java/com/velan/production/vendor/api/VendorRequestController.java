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
    @Operation(summary = "Get vendor request flags, single verification setting, and V2 QC mode")
    public VendorRequestConfigResponse getConfig(@AuthenticationPrincipal AuthenticatedUser actor) {
        boolean isAdmin = actor != null && actor.roles() != null && actor.roles().contains("ADMIN");
        boolean v2Enabled = service.isV2Enabled();
        return new VendorRequestConfigResponse(
                service.isVendorRequestEnabled(),
                service.getSingleVerificationSetting(),
                isAdmin,
                service.isReturnQcEnabled(),
                v2Enabled,
                v2Enabled ? service.getQcModeSetting() : null);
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
    @Operation(summary = "Admin-only toggle for Single verification or V2 qcMode (RM / PRODUCTION / BOTH)")
    public Map<String, Object> updateSettings(
            @RequestBody UpdateSettingsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new ValidationException("Request body is required");
        }
        UUID actorId = actor != null ? actor.userId() : null;
        if (service.isV2Enabled() && request.qcMode() != null && !request.qcMode().isBlank()) {
            String mode = service.updateQcModeSetting(request.qcMode(), actorId);
            return Map.of("singleVerification", "RM".equals(mode), "qcMode", mode);
        }
        if (request.singleVerification() == null) {
            throw new ValidationException("singleVerification or qcMode is required");
        }
        boolean updated = service.updateSingleVerificationSetting(request.singleVerification(), actorId);
        return Map.of("singleVerification", updated);
    }

    @PostMapping("/{markId}/retry")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    @Operation(summary = "Retry a failed RM vendor DC request send")
    public Map<String, Object> retry(@PathVariable UUID markId) {
        service.retryFailedSend(markId);
        return Map.of("markId", markId, "sendStatus", "PENDING");
    }

    @GetMapping("/mismatches")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "List DUAL QC mismatches for Admin review")
    public List<VendorReturnQcService.MismatchItem> listMismatches() {
        return returnQcService.listMismatches();
    }

    @PostMapping("/mismatches/{mismatchId}/resolve")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Resolve a DUAL QC mismatch (ACCEPT_PRODUCTION or RE_INSPECT) with mandatory reason")
    public VendorReturnQcService.MismatchResolveResponse resolveMismatch(
            @PathVariable UUID mismatchId,
            @RequestBody ResolveMismatchRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null) {
            throw new ValidationException("Request body is required");
        }
        return returnQcService.resolveMismatch(
                mismatchId,
                request.action(),
                request.reason(),
                actor != null ? actor.userId() : null);
    }

    @GetMapping("/anomalies")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "List return qty anomalies and verdict send conflicts/failures for Admin review")
    public List<VendorReturnQcService.AnomalyItem> listAnomalies() {
        return returnQcService.listAnomalies();
    }

    @PostMapping("/{markId}/retry-verdict")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Retry a failed SINGLE mode RM QC verdict send")
    public Map<String, Object> retryVerdict(@PathVariable UUID markId) {
        returnQcService.retryFailedVerdictSend(markId);
        return Map.of("markId", markId, "verdictSendStatus", "PENDING");
    }

    @GetMapping("/single-mixed-batches")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "List SINGLE mode mixed pass+reject RM QC batches held for Admin serial selection")
    public List<VendorReturnQcService.SingleMixedBatchItem> listSingleMixedBatches() {
        return returnQcService.listSingleMixedBatches();
    }

    @PostMapping("/{markId}/resolve-single-batch")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Resolve a held SINGLE mode mixed RM QC batch by selecting failed serial(s)")
    public VendorReturnQcService.SingleMixedBatchResolveResponse resolveSingleMixedBatch(
            @PathVariable UUID markId,
            @RequestBody ResolveSingleBatchRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null || request.failedPieceOperationIds() == null) {
            throw new ValidationException("failedPieceOperationIds is required");
        }
        return returnQcService.resolveSingleMixedBatch(
                markId,
                request.failedPieceOperationIds(),
                request.reason(),
                actor != null ? actor.userId() : null);
    }

    @GetMapping("/rework-cycles")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE') or @permissions.has('VENDOR_TRACKING_VIEW') or hasRole('ADMIN')")
    @Operation(summary = "List V4 vendor rework cycles with hidden reworkRef, rework DC, return, and QC status")
    public List<VendorReturnQcService.ReworkCycleItem> listReworkCycles() {
        return returnQcService.listReworkCycles();
    }

    public record VendorRequestConfigResponse(
            boolean enabled,
            boolean singleVerification,
            boolean canEditSettings,
            boolean returnQcEnabled,
            boolean v2Enabled,
            String qcMode) {
    }

    public record UpdateSettingsRequest(Boolean singleVerification, String qcMode) {
    }

    public record ResolveMismatchRequest(String action, String reason) {
    }

    public record ResolveSingleBatchRequest(List<UUID> failedPieceOperationIds, String reason) {
    }
}
