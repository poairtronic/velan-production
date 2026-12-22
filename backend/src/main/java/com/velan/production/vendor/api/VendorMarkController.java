package com.velan.production.vendor.api;

import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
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

    public VendorMarkController(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
                       COALESCE((
                           SELECT STRING_AGG(dt.dc_number, ', ' ORDER BY dt.created_at ASC)
                           FROM vendor_mark_dc_links l
                           JOIN vendor_dc_trackers dt ON dt.id = l.vendor_dc_tracker_id
                           WHERE l.vendor_mark_id = vm.id
                       ), '') AS dc_numbers,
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
                    rs.getString("status"),
                    rs.getString("dc_numbers"),
                    createdAt.toString(),
                    daysSince,
                    serials);
        });

        return new VendorMarkPageResponse(items, safePage, safeSize, totalElements, totalPages);
    }

    @PostMapping("/{markId}/cancel")
    @PreAuthorize("@permissions.has('OPERATION_CONTROL_MANAGE')")
    @Operation(summary = "Cancel remaining unlinked quantity on a vendor mark and return pieces to Waiting Queue")
    @Transactional
    public Map<String, Object> cancelMark(
            @PathVariable UUID markId,
            @AuthenticationPrincipal AuthenticatedUser actor) {
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT id, quantity, dc_linked_quantity, cancelled_quantity
                FROM vendor_marks
                WHERE id = :id
                FOR UPDATE
                """, new MapSqlParameterSource("id", markId));
        if (row.isEmpty()) {
            throw new NotFoundException("Vendor mark not found");
        }
        int qty = ((Number) row.get("quantity")).intValue();
        int dcLinked = ((Number) row.get("dc_linked_quantity")).intValue();
        int cancelled = ((Number) row.get("cancelled_quantity")).intValue();
        int unlinked = qty - dcLinked - cancelled;
        if (unlinked <= 0) {
            throw new ValidationException("No unlinked quantity remaining to cancel");
        }

        String nextStatus = dcLinked == 0 ? "CANCELLED" : "AT_VENDOR";
        jdbc.update("""
                UPDATE vendor_marks
                SET cancelled_quantity = cancelled_quantity + :unlinked,
                    status = :status,
                    cancelled_by = :actorId,
                    cancelled_at = NOW(),
                    version = version + 1
                WHERE id = :id
                """, new MapSqlParameterSource()
                .addValue("id", markId)
                .addValue("unlinked", unlinked)
                .addValue("status", nextStatus)
                .addValue("actorId", actor != null ? actor.userId() : null));

        jdbc.update("""
                UPDATE piece_operations
                SET route_type = NULL,
                    routed_by = NULL,
                    routed_at = NULL,
                    vendor_mark_id = NULL,
                    version = version + 1
                WHERE id IN (
                    SELECT po.id
                    FROM piece_operations po
                    JOIN pieces p ON p.id = po.piece_id
                    WHERE po.vendor_mark_id = :markId
                      AND po.status IN ('WAITING', 'READY')
                    ORDER BY p.serial_no DESC
                    LIMIT :unlinked
                )
                """, new MapSqlParameterSource()
                .addValue("markId", markId)
                .addValue("unlinked", unlinked));

        return Map.of("markId", markId, "cancelledQuantity", unlinked, "status", nextStatus);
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
            List<String> pieceSerials) {}

    public record VendorMarkPageResponse(
            List<VendorMarkItem> items,
            int page,
            int size,
            long totalElements,
            int totalPages) {}
}
