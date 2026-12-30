package com.velan.production.vendor.api;

import com.velan.production.integration.api.IntegrationResult;
import com.velan.production.integration.api.RmDcDto;
import com.velan.production.integration.api.RmDcLineDto;
import com.velan.production.integration.api.RmVendorDcReadPort;
import com.velan.production.integration.api.RmVendorDto;
import com.velan.production.vendor.api.RmReadDtos.EnrichedRmDc;
import com.velan.production.vendor.api.RmReadDtos.EnrichedRmDcLine;
import com.velan.production.vendor.api.RmReadDtos.EnrichedRmDcsResponse;
import com.velan.production.vendor.api.RmReadDtos.MatchingRequestCandidate;
import com.velan.production.vendor.api.RmReadDtos.RmVendorsResponse;
import com.velan.production.vendor.internal.application.VendorRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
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
    private final NamedParameterJdbcTemplate jdbc;

    public RmReadController(RmVendorDcReadPort readPort) {
        this(readPort, null);
    }

    @Autowired
    public RmReadController(RmVendorDcReadPort readPort, NamedParameterJdbcTemplate jdbc) {
        this.readPort = Objects.requireNonNull(readPort, "readPort must not be null");
        this.jdbc = jdbc;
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

    @Operation(summary = "List live RM Type 1 delivery challans (enriched with unlinked Production product warnings)")
    @GetMapping("/dcs")
    @PreAuthorize("hasAnyRole('ADMIN', 'PM', 'QC')")
    public EnrichedRmDcsResponse listType1Dcs(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status) {
        IntegrationResult<List<RmDcDto>> result = readPort.fetchType1Dcs();
        if (result.isDisabled()) {
            return new EnrichedRmDcsResponse(false, result.state().name(), DISABLED_MESSAGE, 0, List.of());
        }
        if (result.isFailed()) {
            return new EnrichedRmDcsResponse(
                    false, result.state().name(), toFriendlyFailureMessage(result.message(), "Type 1 DCs"), 0, List.of());
        }
        String term = normalizeSearch(q);
        String statusFilter = normalizeSearch(status);
        List<RmDcDto> filtered = result.data().stream()
                .filter(dc -> statusFilter == null
                        || (dc.status() != null && dc.status().toLowerCase(Locale.ROOT).equals(statusFilter)))
                .filter(dc -> term == null || matchesDc(dc, term))
                .toList();

        List<Map<String, Object>> prodProducts = List.of();
        List<Map<String, Object>> openRequests = List.of();
        boolean hasUnlinked = filtered.stream()
                .flatMap(dc -> dc.items().stream())
                .anyMatch(l -> l.requestId() == null || l.requestId().isBlank());
        if (jdbc != null && hasUnlinked) {
            prodProducts = jdbc.queryForList("""
                    SELECT sh.sc_number, sh.rm_sc_ref, pr.name AS product_name
                    FROM sc_products sp
                    JOIN sc_headers sh ON sh.id = sp.sc_id
                    JOIN products pr ON pr.id = sp.product_id
                    WHERE sh.status = 'ACTIVE'
                    """, new MapSqlParameterSource());
            openRequests = jdbc.queryForList("""
                    SELECT vm.id AS mark_id,
                           vm.request_id,
                           sh.sc_number,
                           sh.rm_sc_ref,
                           pr.name AS product_name,
                           o.name AS operation_name,
                           v.name AS vendor_name,
                           COALESCE(vm.pending_qty, GREATEST(0, vm.quantity - vm.cancelled_quantity - vm.dc_linked_quantity)) AS pending_qty
                    FROM vendor_marks vm
                    JOIN sc_headers sh ON sh.id = vm.sc_id
                    JOIN sc_products sp ON sp.id = vm.sc_product_id
                    JOIN products pr ON pr.id = sp.product_id
                    JOIN operations o ON o.id = vm.operation_id
                    JOIN vendors v ON v.id = vm.vendor_id
                    WHERE vm.request_id IS NOT NULL
                      AND vm.status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED')
                    """, new MapSqlParameterSource());
        }

        List<EnrichedRmDc> enrichedDcs = new ArrayList<>(filtered.size());
        for (RmDcDto dc : filtered) {
            List<EnrichedRmDcLine> enrichedLines = new ArrayList<>(dc.items().size());
            for (RmDcLineDto line : dc.items()) {
                boolean unlinkedProd = false;
                List<MatchingRequestCandidate> candidates = List.of();
                if ((line.requestId() == null || line.requestId().isBlank()) && jdbc != null) {
                    unlinkedProd = matchesAnyScProduct(line, prodProducts);
                    if (unlinkedProd) {
                        List<MatchingRequestCandidate> found = new ArrayList<>();
                        for (Map<String, Object> req : openRequests) {
                            int pend = ((Number) req.get("pending_qty")).intValue();
                            if (pend < line.qtySent()) {
                                continue;
                            }
                            if (matchesScRow(line, req)
                                    && VendorRequestService.productsMatchExactHmLm(
                                            String.valueOf(req.get("product_name")), line.productName())) {
                                found.add(new MatchingRequestCandidate(
                                        (UUID) req.get("mark_id"),
                                        (UUID) req.get("request_id"),
                                        String.valueOf(req.get("operation_name")),
                                        String.valueOf(req.get("vendor_name")),
                                        pend));
                            }
                        }
                        candidates = found;
                    }
                }
                enrichedLines.add(new EnrichedRmDcLine(
                        line.lineId(),
                        line.dcItemId() != null ? line.dcItemId() : line.lineId(),
                        line.requestId(),
                        line.scId(),
                        line.scNumber(),
                        line.productName(),
                        line.qtySent(),
                        line.qtyReceived(),
                        line.actualReceivedQty(),
                        line.qcPassedQty(),
                        line.qcRejectedQty(),
                        unlinkedProd,
                        candidates,
                        line.setHalf()));
            }
            enrichedDcs.add(new EnrichedRmDc(
                    dc.id(), dc.dcNumber(), dc.type(), dc.date(), dc.status(),
                    dc.vendorId(), dc.vendorName(), dc.processName(), enrichedLines));
        }

        return new EnrichedRmDcsResponse(true, result.state().name(), null, enrichedDcs.size(), enrichedDcs);
    }

    private static boolean matchesAnyScProduct(RmDcLineDto line, List<Map<String, Object>> prodProducts) {
        for (Map<String, Object> row : prodProducts) {
            if (matchesScRow(line, row)
                    && VendorRequestService.productsMatchExactHmLm(
                            String.valueOf(row.get("product_name")), line.productName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesScRow(RmDcLineDto line, Map<String, Object> row) {
        Object rmScRef = row.get("rm_sc_ref");
        if (rmScRef != null && line.scId() != null
                && String.valueOf(rmScRef).trim().equalsIgnoreCase(line.scId().trim())) {
            return true;
        }
        Object scNo = row.get("sc_number");
        return scNo != null && line.scNumber() != null
                && String.valueOf(scNo).trim().equalsIgnoreCase(line.scNumber().trim());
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
