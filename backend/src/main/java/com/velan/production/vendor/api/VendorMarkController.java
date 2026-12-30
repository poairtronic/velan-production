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
import java.util.LinkedHashMap;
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
                       , vm.rm_dc_line_closed
                       , (
                           SELECT COUNT(*)
                           FROM vendor_rework_cycles vrc
                           WHERE vrc.vendor_mark_id = vm.id
                             AND vrc.rework_dc_number IS NULL
                             AND vrc.status NOT IN ('PASSED', 'MARKED_OKAY', 'CLOSED_NO_REWORK', 'CLOSED')
                             AND NOT (
                                 vrc.status = 'FAILED_REWORK'
                                 AND EXISTS (
                                     SELECT 1 FROM vendor_rework_cycles child
                                     WHERE child.parent_rework_id = vrc.id
                                 )
                             )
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
                             AND vrc.status NOT IN ('PASSED', 'MARKED_OKAY', 'CLOSED_NO_REWORK', 'CLOSED')
                             AND NOT (
                                 vrc.status = 'FAILED_REWORK'
                                 AND EXISTS (
                                     SELECT 1 FROM vendor_rework_cycles child
                                     WHERE child.parent_rework_id = vrc.id
                                 )
                             )
                       ) AS rework_open_count
                       , (
                           SELECT STRING_AGG(DISTINCT vrc.rework_dc_number, ', ')
                           FROM vendor_rework_cycles vrc
                           WHERE vrc.vendor_mark_id = vm.id
                             AND vrc.rework_dc_number IS NOT NULL
                       ) AS rework_dc_numbers
                       , (
                           SELECT vrc.rework_vendor_change_note
                           FROM vendor_rework_cycles vrc
                           WHERE vrc.vendor_mark_id = vm.id
                             AND vrc.rework_vendor_changed = TRUE
                           ORDER BY vrc.updated_at DESC
                           LIMIT 1
                       ) AS rework_vendor_change_note
                """
                : """
                       , NULL::boolean AS rm_dc_line_closed
                       , 0 AS open_rework_no_dc_count
                       , 0 AS rework_cycle_count
                       , 0 AS rework_open_count
                       , NULL::text AS rework_dc_numbers
                       , NULL::text AS rework_vendor_change_note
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
                       vm.settled_rm_rejected_qty,
                       vm.pending_qty,
                       vm.requested_vendor_name,
                       vm.vendor_changed,
                       vm.vendor_change_note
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
            Boolean rmDcLineClosed = (Boolean) rs.getObject("rm_dc_line_closed");
            int openReworkNoDc = rs.getInt("open_rework_no_dc_count");
            int reworkCycleCount = rs.getInt("rework_cycle_count");
            int reworkOpenCount = rs.getInt("rework_open_count");
            int effectiveQty = Math.max(0, qty - cancelled);
            int settledPassed;
            int settledRejected;
            boolean closed;
            Boolean productionQcEnabled;
            if ("SINGLE".equals(verificationMode) || "RM".equals(verificationMode)) {
                productionQcEnabled = Boolean.FALSE;
                settledPassed = settledRmPassed;
                settledRejected = settledRmRejected;
                // S3 / contract: close ONLY on rm_dc_line_closed = TRUE (NULL means not closed)
                closed = Boolean.TRUE.equals(rmDcLineClosed);
            } else if ("PRODUCTION".equals(verificationMode)) {
                productionQcEnabled = Boolean.TRUE;
                settledPassed = settledProdPassed;
                settledRejected = settledProdRejected;
                // S3 / contract: close ONLY on rm_dc_line_closed = TRUE (NULL means not closed)
                closed = Boolean.TRUE.equals(rmDcLineClosed);
            } else if ("DUAL".equals(verificationMode) || "BOTH".equals(verificationMode)) {
                // Legacy rows kept readable only
                productionQcEnabled = null;
                settledPassed = settledProdPassed;
                settledRejected = settledProdRejected;
                closed = effectiveQty > 0 && "RETURNED".equals(markStatus)
                        && (settledProdPassed + settledProdRejected >= effectiveQty)
                        && ("BOTH".equals(verificationMode) || settledRmPassed + settledRmRejected >= effectiveQty);
            } else {
                productionQcEnabled = null;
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

            Integer pendingQtyObj = (Integer) rs.getObject("pending_qty");
            int pendingQty = pendingQtyObj != null ? pendingQtyObj : Math.max(0, qty - dcLinked - cancelled);
            String requestedVendorName = rs.getString("requested_vendor_name");
            boolean vendorChanged = rs.getBoolean("vendor_changed");
            String vendorChangeNote = rs.getString("vendor_change_note");
            String reworkDcNumbers = rs.getString("rework_dc_numbers");
            String reworkVendorChangeNote = rs.getString("rework_vendor_change_note");
            boolean reworkInRm = Boolean.FALSE.equals(productionQcEnabled)
                    && settledRmRejected > 0
                    && !closed;

            return new VendorMarkItem(
                    rs.getObject("id", UUID.class),
                    rs.getString("sc_number"),
                    rs.getString("po_number"),
                    rs.getString("product_name"),
                    rs.getString("operation_name"),
                    rs.getObject("vendor_id", UUID.class),
                    rs.getString("vendor_name"),
                    qty,
                    pendingQty,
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
                    productionQcEnabled,
                    reworkOpenCount,
                    requestedVendorName,
                    vendorChanged,
                    vendorChangeNote,
                    reworkInRm,
                    reworkDcNumbers,
                    reworkVendorChangeNote,
                    List.of());
        });

        // Batch-load S2 dcLines for returned marks (no N+1)
        List<UUID> markIds = items.stream().map(item -> item.id()).toList();
        if (!markIds.isEmpty()) {
            Map<UUID, List<DcLineView>> linesByMarkId = new LinkedHashMap<>();
            jdbc.query("""
                    SELECT vendor_mark_id, dc_id, dc_number, dc_item_id, vendor_id, vendor_name,
                           vendor_changed_from, quantity, dc_status, rm_returned_qty_seen,
                           rm_qc_pending_qty, rm_qc_passed_qty, rm_qc_rejected_qty,
                           settled_prod_passed_qty, settled_prod_rejected_qty,
                           settled_rm_passed_qty, settled_rm_rejected_qty,
                           rm_dc_line_closed,
                           actual_received_qty, admin_closed, admin_closed_qty,
                           admin_closed_at, admin_closed_by, admin_close_reason
                    FROM vendor_request_dc_lines
                    WHERE vendor_mark_id IN (:ids)
                    ORDER BY created_at ASC, dc_number ASC
                    """, new MapSqlParameterSource("ids", markIds), rs -> {
                UUID mId = rs.getObject("vendor_mark_id", UUID.class);
                java.sql.Timestamp acTs = rs.getTimestamp("admin_closed_at");
                linesByMarkId.computeIfAbsent(mId, k -> new ArrayList<>()).add(new DcLineView(
                        rs.getString("dc_id"),
                        rs.getString("dc_number"),
                        rs.getString("dc_item_id"),
                        rs.getString("vendor_id"),
                        rs.getString("vendor_name"),
                        rs.getString("vendor_changed_from"),
                        rs.getInt("quantity"),
                        rs.getString("dc_status"),
                        rs.getInt("rm_returned_qty_seen"),
                        rs.getInt("rm_qc_pending_qty"),
                        rs.getInt("rm_qc_passed_qty"),
                        rs.getInt("rm_qc_rejected_qty"),
                        rs.getInt("settled_prod_passed_qty"),
                        rs.getInt("settled_prod_rejected_qty"),
                        rs.getInt("settled_rm_passed_qty"),
                        rs.getInt("settled_rm_rejected_qty"),
                        Boolean.TRUE.equals(rs.getObject("rm_dc_line_closed")),
                        (Integer) rs.getObject("actual_received_qty"),
                        Boolean.TRUE.equals(rs.getObject("admin_closed")),
                        (Integer) rs.getObject("admin_closed_qty"),
                        acTs != null ? acTs.toInstant().toString() : null,
                        rs.getString("admin_closed_by"),
                        rs.getString("admin_close_reason")));
            });

            List<VendorMarkItem> enriched = new ArrayList<>(items.size());
            for (VendorMarkItem item : items) {
                List<DcLineView> dls = linesByMarkId.getOrDefault(item.id(), List.of());
                if (dls.isEmpty()) {
                    enriched.add(item);
                } else {
                    String allDcNumbers = dls.stream().map(dl -> dl.dcNumber()).distinct()
                            .reduce((a, b) -> a + ", " + b).orElse(item.dcNumbers());
                    enriched.add(new VendorMarkItem(
                            item.id(), item.scNumber(), item.poNumber(), item.productName(), item.operationName(),
                            item.vendorId(), item.vendorName(), item.quantity(), item.waitingForDcQty(),
                            item.atVendorQty(), item.returnedQty(), item.cancelledQty(), item.status(),
                            allDcNumbers, item.createdAt(), item.daysSince(), item.pieceSerials(),
                            item.requestId(), item.rmVendorId(), item.verificationMode(), item.sendStatus(),
                            item.lastError(), item.settledPassedQty(), item.settledRejectedQty(), item.closed(),
                            item.productionQcEnabled(), item.reworkOpenCount(), item.requestedVendorName(),
                            item.vendorChanged(), item.vendorChangeNote(),
                            item.reworkInRm(), item.reworkDcNumbers(), item.reworkVendorChangeNote(), dls));
                }
            }
            items = enriched;
        }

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

    public record DcLineView(
            String dcId,
            String dcNumber,
            String dcItemId,
            String vendorId,
            String vendorName,
            String vendorChangedFrom,
            int quantity,
            String dcStatus,
            int returnedQty,
            int qcPendingQty,
            int qcPassedQty,
            int qcRejectedQty,
            int settledProdPassedQty,
            int settledProdRejectedQty,
            int settledRmPassedQty,
            int settledRmRejectedQty,
            boolean dcLineClosed,
            Integer actualReceivedQty,
            boolean adminClosed,
            Integer adminClosedQty,
            String adminClosedAt,
            String adminClosedBy,
            String adminCloseReason) {}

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
            Boolean productionQcEnabled,
            int reworkOpenCount,
            String requestedVendorName,
            boolean vendorChanged,
            String vendorChangeNote,
            boolean reworkInRm,
            String reworkDcNumbers,
            String reworkVendorChangeNote,
            List<DcLineView> dcLines) {}

    public record VendorMarkPageResponse(
            List<VendorMarkItem> items,
            int page,
            int size,
            long totalElements,
            int totalPages) {}
}
