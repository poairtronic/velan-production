package com.velan.production.vendor.api;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.ServiceUnavailableException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.vendor.internal.application.VendorRequestService;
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

    public VendorRequestController(VendorRequestService service) {
        this.service = service;
    }

    @GetMapping("/config")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get VENDOR_REQUEST_ENABLED flag and single verification setting")
    public VendorRequestConfigResponse getConfig(@AuthenticationPrincipal AuthenticatedUser actor) {
        boolean isAdmin = actor != null && actor.roles() != null && actor.roles().contains("ADMIN");
        return new VendorRequestConfigResponse(
                service.isVendorRequestEnabled(),
                service.getSingleVerificationSetting(),
                isAdmin);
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
    @Operation(summary = "Admin-only toggle for Single verification (default ON)")
    public Map<String, Boolean> updateSettings(
            @RequestBody UpdateSettingsRequest request,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        if (request == null || request.singleVerification() == null) {
            throw new ValidationException("singleVerification is required");
        }
        boolean updated = service.updateSingleVerificationSetting(
                request.singleVerification(),
                actor != null ? actor.userId() : null);
        return Map.of("singleVerification", updated);
    }

    @PostMapping("/{markId}/retry")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    @Operation(summary = "Retry a failed RM vendor DC request send")
    public Map<String, Object> retry(@PathVariable UUID markId) {
        service.retryFailedSend(markId);
        return Map.of("markId", markId, "sendStatus", "PENDING");
    }

    public record VendorRequestConfigResponse(
            boolean enabled,
            boolean singleVerification,
            boolean canEditSettings) {
    }

    public record UpdateSettingsRequest(Boolean singleVerification) {
    }
}
