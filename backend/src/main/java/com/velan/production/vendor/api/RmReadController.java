package com.velan.production.vendor.api;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmVendorDcReadPort;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.vendor.api.RmReadDtos.RmDcsResponse;
import com.velan.production.vendor.api.RmReadDtos.RmVendorsResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only proxy endpoints for RM V1 vendors and Type 1 delivery challans.
 * Leaves {@code GET /api/v1/vendors} and manual vendor DC endpoints completely untouched.
 */
@Tag(name = "RM Read-Only", description = "Live read-only RM vendors and Type 1 DCs")
@RestController
@RequestMapping("/api/v1/rm")
public class RmReadController {

    private static final String DISABLED_MESSAGE =
            "RM integration is currently disabled. Enable RM V1 sync to view live RM data.";

    private final RmVendorDcReadPort readPort;

    public RmReadController(RmVendorDcReadPort readPort) {
        this.readPort = Objects.requireNonNull(readPort, "readPort must not be null");
    }

    @Operation(summary = "List live RM vendors (read-only)")
    @GetMapping("/vendors")
    @PreAuthorize("hasAnyRole('ADMIN', 'PM')")
    public RmVendorsResponse listVendors(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Boolean active) {
        IntegrationResult<List<RmVendorDto>> result = readPort.fetchVendors();
        if (result.isDisabled()) {
            return new RmVendorsResponse(false, result.state().name(), DISABLED_MESSAGE, 0, List.of());
        }
        if (result.isFailed()) {
            return new RmVendorsResponse(
                    false, result.state().name(), toFriendlyFailureMessage(result.message(), "vendors"), 0, List.of());
        }
        String term = normalizeSearch(q);
        List<RmVendorDto> filtered = result.data().stream()
                .filter(v -> active == null || v.active() == active)
                .filter(v -> term == null
                        || containsIgnoreCase(v.code(), term)
                        || containsIgnoreCase(v.name(), term))
                .toList();
        return new RmVendorsResponse(true, result.state().name(), null, filtered.size(), filtered);
    }

    @Operation(summary = "List live RM Type 1 delivery challans (read-only)")
    @GetMapping("/dcs")
    @PreAuthorize("hasAnyRole('ADMIN', 'PM', 'QC')")
    public RmDcsResponse listType1Dcs(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status) {
        IntegrationResult<List<RmDcDto>> result = readPort.fetchType1Dcs();
        if (result.isDisabled()) {
            return new RmDcsResponse(false, result.state().name(), DISABLED_MESSAGE, 0, List.of());
        }
        if (result.isFailed()) {
            return new RmDcsResponse(
                    false, result.state().name(), toFriendlyFailureMessage(result.message(), "Type 1 DCs"), 0, List.of());
        }
        String term = normalizeSearch(q);
        String statusFilter = normalizeSearch(status);
        List<RmDcDto> filtered = result.data().stream()
                .filter(dc -> statusFilter == null
                        || (dc.status() != null && dc.status().toLowerCase(Locale.ROOT).equals(statusFilter)))
                .filter(dc -> term == null || matchesDc(dc, term))
                .toList();
        return new RmDcsResponse(true, result.state().name(), null, filtered.size(), filtered);
    }

    private static boolean matchesDc(RmDcDto dc, String term) {
        if (containsIgnoreCase(dc.dcNumber(), term)
                || containsIgnoreCase(dc.vendorName(), term)
                || containsIgnoreCase(dc.processName(), term)
                || containsIgnoreCase(dc.status(), term)) {
            return true;
        }
        return dc.items().stream().anyMatch(item ->
                containsIgnoreCase(item.scNumber(), term)
                        || containsIgnoreCase(item.productName(), term));
    }

    private static String normalizeSearch(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean containsIgnoreCase(String value, String lowerTerm) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerTerm);
    }

    private static String toFriendlyFailureMessage(String rawMessage, String resourceLabel) {
        String lower = rawMessage == null ? "" : rawMessage.toLowerCase(Locale.ROOT);
        if (lower.contains("http 404")) {
            return "RM " + resourceLabel + " endpoint was not found (HTTP 404). Verify RM deployment.";
        }
        if (lower.contains("http 401") || lower.contains("http 403")) {
            return "RM rejected the integration credentials (" + extractStatus(rawMessage) + "). Check server RM_INTEGRATION_KEY.";
        }
        if (lower.contains("timed out") || lower.contains("timeout")) {
            return "RM request timed out while loading " + resourceLabel + ". Please try again.";
        }
        if (lower.contains("rm_integration_key is not configured")) {
            return "RM integration key is not configured on the server.";
        }
        return "Unable to load " + resourceLabel + " from RM right now. Please try again later.";
    }

    private static String extractStatus(String rawMessage) {
        if (rawMessage != null && rawMessage.contains("403")) {
            return "HTTP 403";
        }
        return "HTTP 401";
    }
}
