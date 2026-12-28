package com.velan.production.vendor.api;

import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.vendor.internal.application.VendorRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/vendor-marks")
@Tag(name = "Vendor Marks", description = "Phase S4/S5 vendor mark listing, filtering, paging and cancellation")
public class VendorMarkController {

    private final NamedParameterJdbcTemplate jdbc;
    private final VendorRequestService vendorRequestService;

    public VendorMarkController(
            NamedParameterJdbcTemplate jdbc,
            VendorRequestService vendorRequestService) {
        this.jdbc = jdbc;
        this.vendorRequestService = vendorRequestService;
    }

    @GetMapping
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE') or @permissions.has('VENDOR_DC_VIEW') or @permissions.has('PLANNING_VIEW')")
    @Operation(summary = "List vendor marks with server-side filters, paging, and piece serials")
    @Transactional(readOnly = true)
    public VendorMarkPageResponse listMarks(
            @RequestParam(required = false) UUID vendorId,
            @RequestParam(required = false) String scNumber,
            @RequestParam(required = false) String poNumber,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        int offset = safePage * safeSize;
        String scFilter = (scNumber != null && !scNumber.isBlank()) ? scNumber.trim() : null;
        String poFilter = (poNumber != null && !poNumber.isBlank()) ? poNumber.trim() : null;
        String statusFilter = (status != null && !status.isBlank()) ? status.trim().toUpperCase() : null;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("vendorId", vendorId)
                .addValue("scNumber", scFilter)
                .addValue("poNumber", poFilter)
                .addValue("productId", productId)
                .addValue("status", statusFilter)
                .addValue("limit", safeSize)
                .addValue("offset", offset);

        String whereClause = """
                WHERE (CAST(:vendorId AS uuid) IS NULL OR vm.vendor_id = CAST(:vendorId AS uuid))
                  AND (CAST(:productId AS uuid) IS NULL OR pr.id = CAST(:productId AS uuid))
                  AND (CAST(:status AS text) IS NULL OR vm.status = CAST(:status AS text))
                  AND (CAST(:scNumber AS text) IS NULL OR LOWER(sh.sc_number) LIKE LOWER(CONCAT('%', CAST(:scNumber AS text), '%')))
                  AND (CAST(:poNumber AS text) IS NULL OR LOWER(COALESCE(pur.po_number, '')) LIKE LOWER(CONCAT('%', CAST(:poNumber AS text), '%')))
                """;

        Long totalObj = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM vendor_marks vm
                JOIN sc_headers sh ON sh.id = vm.sc_id
                LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                """ + whereClause, params, Long.class);
        long totalElements = totalObj != null ? totalObj : 0L;
        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / safeSize);

        boolean v2Enabled = vendorRequestService.isV2Enabled();
        String v2SelectCols = v2Enabled
                ? """
                       , vm.rm_record_passed_qty
                       , vm.rm_record_rejected_qty
                       , vm.rm_record_remarks
                       , vm.rm_dc_line_closed
                       , (
                           SELECT COUNT(*)
                           FROM vendor_rework_cycles vrc
                           WHERE vrc.vendor_mark_id = vm.id
                             AND vrc.rework_dc_number IS NULL
                             AND vrc.status NOT IN ('CLOSED', 'PASSED')
                       ) AS open_rework_no_dc_count
                       , (
                           SELECT COUNT(*)
                           FROM vendor_rework_cycles vrc
                           WHERE vrc.vendor_mark_id = vm.id
                       ) AS rework_cycle_count
                       , (
                           SELECT COUNT(*)
                           FROM vendor_rework_cycles vrc
                           WHERE vrc.vendor_mark_id = vm.id
                             AND vrc.status NOT IN ('CLOSED', 'PASSED')
                       ) AS rework_open_count
                """
                : """
                       , NULL::int AS rm_record_passed_qty
                       , NULL::int AS rm_record_rejected_qty
                       , NULL::text AS rm_record_remarks
                       , NULL::boolean AS rm_dc_line_closed
                       , 0 AS open_rework_no_dc_count
                       , 0 AS rework_cycle_count
                       , 0 AS rework_open_count
                """;

        Instant now = Instant.now();
        List<VendorMarkItem> items = jdbc.query("""
                SELECT vm.id,
                       sh.sc_number,
                       COALESCE(pur.po_number, '') AS po_number,
                       pr.name AS product_name,
                       o.name AS operation_name,
                       vm.vendor_id,
                       v.name AS vendor_name,
                       vm.quantity,
                       vm.dc_linked_quantity,
                       vm.returned_quantity,
                       vm.cancelled_quantity,
                       vm.status,
                       vm.created_at,
                       vm.request_id,
                       vm.rm_vendor_id,
                       vm.verification_mode,
                       vm.send_status,
                       vm.last_error,
                       vm.settled_prod_passed_qty,
                       vm.settled_prod_rejected_qty,
                       vm.settled_rm_passed_qty,
                       vm.settled_rm_rejected_qty
                """ + v2SelectCols + """
                       , COALESCE(
                           NULLIF(vm.dc_number, ''),
                           (
                               SELECT STRING_AGG(dt.dc_number, ', ' ORDER BY dt.created_at ASC)
                               FROM vendor_mark_dc_links l
                               JOIN vendor_dc_trackers dt ON dt.id = l.vendor_dc_tracker_id
                               WHERE l.vendor_mark_id = vm.id
                           ),
                           ''
                       ) AS dc_numbers,
                       (
                           SELECT ARRAY_AGG(p.serial_number || '|' || po.status ORDER BY p.serial_no ASC)
                           FROM piece_operations po
                           JOIN pieces p ON p.id = po.piece_id
                           WHERE po.vendor_mark_id = vm.id
                       ) AS piece_refs
                FROM vendor_marks vm
                JOIN sc_headers sh ON sh.id = vm.sc_id
                LEFT JOIN purchase_orders pur ON pur.id = sh.po_id
                JOIN sc_products sp ON sp.id = vm.sc_product_id
                JOIN products pr ON pr.id = sp.product_id
                JOIN operations o ON o.id = vm.operation_id
                JOIN vendors v ON v.id = vm.vendor_id
                """ + whereClause + """
                ORDER BY vm.created_at DESC
                LIMIT :limit OFFSET :offset
                """, params, (rs, i) -> {
            int qty = rs.getInt("quantity");
            int dcLinked = rs.getInt("dc_linked_quantity");
            int returned = rs.getInt("returned_quantity");
            int cancelled = rs.getInt("cancelled_quantity");
            String markStatus = rs.getString("status");
            String verificationMode = rs.getString("verification_mode");
            int settledProdPassed = rs.getInt("settled_prod_passed_qty");
            int settledProdRejected = rs.getInt("settled_prod_rejected_qty");
            int settledRmPassed = rs.getInt("settled_rm_passed_qty");
            int settledRmRejected = rs.getInt("settled_rm_rejected_qty");
            Integer rmRecordPassed = (Integer) rs.getObject("rm_record_passed_qty");
            Integer rmRecordRejected = (Integer) rs.getObject("rm_record_rejected_qty");
            String rmRecordRemarks = rs.getString("rm_record_remarks");
            Boolean rmDcLineClosed = (Boolean) rs.getObject("rm_dc_line_closed");
            int openReworkNoDc = rs.getInt("open_rework_no_dc_count");
            int reworkCycleCount = rs.getInt("rework_cycle_count");
            int reworkOpenCount = rs.getInt("rework_open_count");
            int effectiveQty = Math.max(0, qty - cancelled);
            int settledPassed;
            int settledRejected;
            boolean closed;
            boolean rmRecordDiffers = false;
            if ("SINGLE".equals(verificationMode) || "RM".equals(verificationMode)) {
                settledPassed = settledRmPassed;
                settledRejected = settledRmRejected;
                closed = effectiveQty > 0 && "RETURNED".equals(markStatus) && (settledRmPassed + settledRmRejected >= effectiveQty);
            } else if ("DUAL".equals(verificationMode)) {
                settledPassed = settledProdPassed;
                settledRejected = settledProdRejected;
                closed = effectiveQty > 0 && "RETURNED".equals(markStatus)
                        && (settledProdPassed + settledProdRejected >= effectiveQty)
                        && (settledRmPassed + settledRmRejected >= effectiveQty);
            } else if ("PRODUCTION".equals(verificationMode) || "BOTH".equals(verificationMode)) {
                settledPassed = settledProdPassed;
                settledRejected = settledProdRejected;
                boolean allQtyDecided = effectiveQty > 0 && "RETURNED".equals(markStatus)
                        && (settledProdPassed + settledProdRejected >= effectiveQty);
                boolean failedReworkDcRaised = settledProdRejected == 0
                        || Boolean.TRUE.equals(rmDcLineClosed)
                        || (reworkCycleCount > 0 && openReworkNoDc == 0);
                closed = allQtyDecided && failedReworkDcRaised;
                if ("BOTH".equals(verificationMode) && rmRecordPassed != null && rmRecordRejected != null) {
                    rmRecordDiffers = rmRecordPassed != settledProdPassed || rmRecordRejected != settledProdRejected;
                }
            } else {
                settledPassed = 0;
                settledRejected = 0;
                closed = false;
            }
            Timestamp createdTs = rs.getTimestamp("created_at");
            Instant createdAt = createdTs != null ? createdTs.toInstant() : now;
            long daysSince = Math.max(0, ChronoUnit.DAYS.between(createdAt, now));

            List<String> serials = new ArrayList<>();
            java.sql.Array arr = rs.getArray("piece_refs");
            if (arr != null) {
                String[] raw = (String[]) arr.getArray();
                for (String s : raw) {
                    serials.add(s);
                }
            }

            return new VendorMarkItem(
                    rs.getObject("id", UUID.class),
                    rs.getString("sc_number"),
                    rs.getString("po_number"),
                    rs.getString("product_name"),
                    rs.getString("operation_name"),
                    rs.getObject("vendor_id", UUID.class),
                    rs.getString("vendor_name"),
                    qty,
                    Math.max(0, qty - dcLinked - cancelled),
                    Math.max(0, dcLinked - returned),
                    returned,
                    cancelled,
                    markStatus,
                    rs.getString("dc_numbers"),
                    createdAt.toString(),
                    daysSince,
                    serials,
                    rs.getObject("request_id", UUID.class),
                    rs.getString("rm_vendor_id"),
                    verificationMode,
                    rs.getString("send_status"),
                    rs.getString("last_error"),
                    settledPassed,
                    settledRejected,
                    closed,
                    rmRecordPassed,
                    rmRecordRejected,
                    rmRecordRemarks,
                    rmRecordDiffers,
                    reworkOpenCount);
        });

        return new VendorMarkPageResponse(items, safePage, safeSize, totalElements, totalPages);
    }

    @PostMapping("/{markId}/cancel")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    @Operation(summary = "Cancel remaining unlinked quantity on a vendor mark and return pieces to Waiting Queue")
    public Map<String, Object> cancelMark(
            @PathVariable UUID markId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        return vendorRequestService.cancelMarkWithRm(markId, actor != null ? actor.userId() : null);
    }

    public record VendorMarkItem(
            UUID id,
            String scNumber,
            String poNumber,
            String productName,
            String operationName,
            UUID vendorId,
            String vendorName,
            int quantity,
            int waitingForDcQty,
            int atVendorQty,
            int returnedQty,
            int cancelledQty,
            String status,
            String dcNumbers,
            String createdAt,
            long daysSince,
            List<String> pieceSerials,
            UUID requestId,
            String rmVendorId,
            String verificationMode,
            String sendStatus,
            String lastError,
            int settledPassedQty,
            int settledRejectedQty,
            boolean closed,
            Integer rmRecordPassedQty,
            Integer rmRecordRejectedQty,
            String rmRecordRemarks,
            boolean rmRecordDiffers,
            int reworkOpenCount) {}

    public record VendorMarkPageResponse(
            List<VendorMarkItem> items,
            int page,
            int size,
            long totalElements,
            int totalPages) {}
}
