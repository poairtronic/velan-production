package com.velan.production.vendor.internal.application;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class VendorMarkDcLinkService {

    private final NamedParameterJdbcTemplate jdbc;

    public VendorMarkDcLinkService(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void linkDcToMarks(UUID dcId, UUID scProductId, UUID snapshotStepId, UUID vendorId, int quantitySent) {
        if (dcId == null || scProductId == null || snapshotStepId == null || vendorId == null || quantitySent <= 0) {
            return;
        }
        List<Map<String, Object>> marks = jdbc.queryForList("""
                SELECT id, quantity, dc_linked_quantity, cancelled_quantity
                FROM vendor_marks
                WHERE sc_product_id = :scProductId
                  AND snapshot_step_id = :snapshotStepId
                  AND vendor_id = :vendorId
                  AND request_id IS NULL
                  AND (quantity - dc_linked_quantity - cancelled_quantity) > 0
                ORDER BY created_at ASC
                FOR UPDATE
                """, new MapSqlParameterSource()
                .addValue("scProductId", scProductId)
                .addValue("snapshotStepId", snapshotStepId)
                .addValue("vendorId", vendorId));

        int remaining = quantitySent;
        for (Map<String, Object> m : marks) {
            if (remaining <= 0) break;
            UUID markId = (UUID) m.get("id");
            int qty = ((Number) m.get("quantity")).intValue();
            int dcLinked = ((Number) m.get("dc_linked_quantity")).intValue();
            int cancelled = ((Number) m.get("cancelled_quantity")).intValue();
            int avail = qty - dcLinked - cancelled;
            if (avail <= 0) continue;

            int take = Math.min(remaining, avail);
            remaining -= take;

            jdbc.update("""
                    INSERT INTO vendor_mark_dc_links (id, vendor_mark_id, vendor_dc_tracker_id, quantity)
                    VALUES (:id, :markId, :dcId, :qty)
                    """, new MapSqlParameterSource()
                    .addValue("id", UUID.randomUUID())
                    .addValue("markId", markId)
                    .addValue("dcId", dcId)
                    .addValue("qty", take));

            jdbc.update("""
                    UPDATE vendor_marks
                    SET dc_linked_quantity = dc_linked_quantity + :take,
                        status = CASE WHEN returned_quantity > 0 THEN 'PARTIALLY_RETURNED' ELSE 'AT_VENDOR' END,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource()
                    .addValue("take", take)
                    .addValue("markId", markId));
        }
    }

    @Transactional
    public void recordInward(UUID dcId, int inwardQty) {
        if (dcId == null || inwardQty <= 0) return;
        List<Map<String, Object>> links = jdbc.queryForList("""
                SELECT l.vendor_mark_id, l.quantity AS link_qty, vm.dc_linked_quantity, vm.returned_quantity
                FROM vendor_mark_dc_links l
                JOIN vendor_marks vm ON vm.id = l.vendor_mark_id
                WHERE l.vendor_dc_tracker_id = :dcId
                ORDER BY l.created_at ASC
                FOR UPDATE OF vm
                """, new MapSqlParameterSource("dcId", dcId));

        int remaining = inwardQty;
        for (Map<String, Object> row : links) {
            if (remaining <= 0) break;
            UUID markId = (UUID) row.get("vendor_mark_id");
            int dcLinked = ((Number) row.get("dc_linked_quantity")).intValue();
            int returned = ((Number) row.get("returned_quantity")).intValue();
            int canReturn = dcLinked - returned;
            if (canReturn <= 0) continue;

            int take = Math.min(remaining, canReturn);
            remaining -= take;

            jdbc.update("""
                    UPDATE vendor_marks
                    SET returned_quantity = returned_quantity + :take,
                        status = CASE
                            WHEN returned_quantity + :take >= quantity - cancelled_quantity THEN 'RETURNED'
                            ELSE 'PARTIALLY_RETURNED'
                        END,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource()
                    .addValue("take", take)
                    .addValue("markId", markId));
        }
    }

    @Transactional
    public void cancelDcLinks(UUID dcId) {
        if (dcId == null) return;
        List<Map<String, Object>> links = jdbc.queryForList("""
                SELECT id, vendor_mark_id, quantity
                FROM vendor_mark_dc_links
                WHERE vendor_dc_tracker_id = :dcId
                """, new MapSqlParameterSource("dcId", dcId));
        for (Map<String, Object> l : links) {
            UUID markId = (UUID) l.get("vendor_mark_id");
            int qty = ((Number) l.get("quantity")).intValue();
            jdbc.update("""
                    UPDATE vendor_marks
                    SET dc_linked_quantity = GREATEST(0, dc_linked_quantity - :qty),
                        status = CASE
                            WHEN GREATEST(0, dc_linked_quantity - :qty) = 0 THEN 'WAITING_FOR_DC'
                            WHEN returned_quantity > 0 THEN 'PARTIALLY_RETURNED'
                            ELSE 'AT_VENDOR'
                        END,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource()
                    .addValue("qty", qty)
                    .addValue("markId", markId));
        }
        jdbc.update("DELETE FROM vendor_mark_dc_links WHERE vendor_dc_tracker_id = :dcId",
                new MapSqlParameterSource("dcId", dcId));
    }

    @Transactional
    public void shortCloseDcLinks(UUID dcId) {
        if (dcId == null) return;
        List<Map<String, Object>> links = jdbc.queryForList("""
                SELECT l.vendor_mark_id, l.quantity, vm.dc_linked_quantity, vm.returned_quantity
                FROM vendor_mark_dc_links l
                JOIN vendor_marks vm ON vm.id = l.vendor_mark_id
                WHERE l.vendor_dc_tracker_id = :dcId
                FOR UPDATE OF vm
                """, new MapSqlParameterSource("dcId", dcId));
        for (Map<String, Object> l : links) {
            UUID markId = (UUID) l.get("vendor_mark_id");
            int linkQty = ((Number) l.get("quantity")).intValue();
            int dcLinked = ((Number) l.get("dc_linked_quantity")).intValue();
            int returned = ((Number) l.get("returned_quantity")).intValue();
            int unreturned = Math.min(linkQty, Math.max(0, dcLinked - returned));
            if (unreturned <= 0) continue;

            jdbc.update("""
                    UPDATE vendor_marks
                    SET dc_linked_quantity = GREATEST(0, dc_linked_quantity - :unreturned),
                        cancelled_quantity = cancelled_quantity + :unreturned,
                        status = CASE
                            WHEN GREATEST(0, dc_linked_quantity - :unreturned) = 0 AND returned_quantity = 0 THEN 'CANCELLED'
                            WHEN returned_quantity > 0 THEN 'PARTIALLY_RETURNED'
                            ELSE 'AT_VENDOR'
                        END,
                        version = version + 1
                    WHERE id = :markId
                    """, new MapSqlParameterSource()
                    .addValue("unreturned", unreturned)
                    .addValue("markId", markId));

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
                        LIMIT :unreturned
                    )
                    """, new MapSqlParameterSource()
                    .addValue("markId", markId)
                    .addValue("unreturned", unreturned));
        }
        jdbc.update("DELETE FROM vendor_mark_dc_links WHERE vendor_dc_tracker_id = :dcId",
                new MapSqlParameterSource("dcId", dcId));
    }
}
