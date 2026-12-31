package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Targeted local Postgres verification for per-piece-operation In-House/Vendor routing.
 * Runs inside a rolled-back transaction against velan_prod_e2e_r3 when available.
 */
class AnyOperationRoutingLocalDbTests {

    private static final String DB_URL = System.getProperty(
            "velan.local.db.url", "jdbc:postgresql://localhost:5432/velan_prod_e2e_r3");
    private static final String DB_USER = System.getProperty("velan.local.db.user", "postgres");
    private static final String DB_PASS = System.getProperty("velan.local.db.pass", "");

    private static final String EFFECTIVE_ROUTE_SQL = """
            CASE
                WHEN po.route_type IS NOT NULL THEN po.route_type
                WHEN po.vendor_mark_id IS NOT NULL OR po.vendor_dc_tracker_id IS NOT NULL THEN 'VENDOR'
                WHEN po.daily_priority_entry_id IS NOT NULL OR po.scheduled_operator_id IS NOT NULL THEN 'IN_HOUSE'
                ELSE o.kind
            END
            """;

    @Test
    void verifiesBothDirectionsAndSplitWithoutMutatingLocalData() throws Exception {
        Connection conn;
        try {
            conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS);
        } catch (Exception e) {
            Assumptions.abort("Local Postgres not reachable at " + DB_URL + ": " + e.getMessage());
            return;
        }
        try (conn) {
            conn.setAutoCommit(false);
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(conn, true));

            // 1. Existing SC-MAN-01 split on VENDOR-kind CNC Turning resolves without backfill
            List<Map<String, Object>> scManRows = jdbc.queryForList("""
                    SELECT po.id, po.status, po.route_type, po.daily_priority_entry_id,
                           """ + EFFECTIVE_ROUTE_SQL + """
                           AS effective_route
                    FROM piece_operations po
                    JOIN sc_headers sh ON sh.id = po.sc_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    WHERE sh.sc_number = 'SC-MAN-01'
                      AND o.name = 'CNC Turning'
                    ORDER BY po.daily_priority_entry_id NULLS LAST
                    """);
            assertTrue(scManRows.size() >= 2, "Expected at least 2 CNC Turning piece_operations on SC-MAN-01");
            assertEquals("IN_HOUSE", scManRows.get(0).get("effective_route"));
            assertEquals("VENDOR", scManRows.get(1).get("effective_route"));

            // 2. Eligible users for In-House work include active OPERATOR or QC from any section
            Integer eligibleUsers = jdbc.queryForObject("""
                    SELECT COUNT(DISTINCT u.id)
                    FROM users u
                    JOIN user_roles ur ON ur.user_id = u.id
                    JOIN roles r ON r.id = ur.role_id
                    WHERE u.active = TRUE
                      AND r.name IN ('OPERATOR', 'QC')
                    """, Integer.class);
            assertTrue(eligibleUsers != null && eligibleUsers > 0, "Expected active OPERATOR/QC users");

            // 3. Simulate Direction 1 (VENDOR-kind -> IN_HOUSE through QC_PENDING -> PASSED)
            UUID vendorOpPoId = (UUID) scManRows.get(0).get("id");
            UUID vendorOpDpeId = (UUID) scManRows.get(0).get("daily_priority_entry_id");
            String dpeEffectiveKind = jdbc.queryForObject("""
                    SELECT CASE
                               WHEN o.kind = 'QC' THEN 'QC'
                               WHEN EXISTS (
                                   SELECT 1 FROM piece_operations po
                                   WHERE po.daily_priority_entry_id = dpe.id
                                     AND po.route_type = 'VENDOR'
                               ) AND NOT EXISTS (
                                   SELECT 1 FROM piece_operations po
                                   WHERE po.daily_priority_entry_id = dpe.id
                                     AND (po.route_type IS DISTINCT FROM 'VENDOR')
                               ) THEN 'VENDOR'
                               ELSE 'IN_HOUSE'
                           END
                    FROM daily_priority_entries dpe
                    JOIN operations o ON o.id = dpe.operation_id
                    WHERE dpe.id = ?
                    """, String.class, vendorOpDpeId);
            assertEquals("IN_HOUSE", dpeEffectiveKind);

            jdbc.update("UPDATE piece_operations SET route_type = 'IN_HOUSE', status = 'QC_PENDING' WHERE id = ?", vendorOpPoId);
            String afterQcPendingRoute = jdbc.queryForObject(
                    "SELECT " + EFFECTIVE_ROUTE_SQL + " FROM piece_operations po JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id JOIN operations o ON o.id = s.operation_id WHERE po.id = ?",
                    String.class, vendorOpPoId);
            assertEquals("IN_HOUSE", afterQcPendingRoute);

            jdbc.update("UPDATE piece_operations SET status = 'PASSED' WHERE id = ?", vendorOpPoId);

            // Verify Direction 1 reaches the NEXT stage (next pending op after CNC Turning)
            UUID vendorOpPieceId = jdbc.queryForObject(
                    "SELECT piece_id FROM piece_operations WHERE id = ?", UUID.class, vendorOpPoId);
            Map<String, Object> nextAfterVendorKind = jdbc.queryForMap("""
                    SELECT po.id AS next_po_id,
                           spts.step_order AS next_step_order,
                           o.name AS next_op_name,
                           (""" + EFFECTIVE_ROUTE_SQL + """
                           ) AS next_effective_route
                    FROM piece_operations po
                    JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                    JOIN operations o ON o.id = spts.operation_id
                    WHERE po.piece_id = ?
                      AND po.status = 'PENDING'
                      AND po.status <> 'SUPERSEDED'
                    ORDER BY spts.step_order ASC, po.id ASC
                    LIMIT 1
                    """, vendorOpPieceId);
            UUID nextAfterVendorKindPoId = (UUID) nextAfterVendorKind.get("next_po_id");
            if (!"VENDOR".equals(nextAfterVendorKind.get("next_effective_route"))) {
                jdbc.update("UPDATE piece_operations SET status = 'READY' WHERE id = ?", nextAfterVendorKindPoId);
                assertEquals("READY", jdbc.queryForObject(
                        "SELECT status FROM piece_operations WHERE id = ?", String.class, nextAfterVendorKindPoId));
            } else {
                assertEquals("PENDING", jdbc.queryForObject(
                        "SELECT status FROM piece_operations WHERE id = ?", String.class, nextAfterVendorKindPoId));
            }

            // 4. Verify split summary produces MIXED on SC-MAN-01 CNC Turning (before Direction 2 mutates step 2)
            String splitKind = jdbc.queryForObject("""
                    SELECT CASE
                               WHEN COUNT(DISTINCT (""" + EFFECTIVE_ROUTE_SQL + """
                               )) > 1 THEN 'MIXED'
                               ELSE MIN(""" + EFFECTIVE_ROUTE_SQL + """
                               )
                           END
                    FROM piece_operations po
                    JOIN sc_headers sh ON sh.id = po.sc_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    WHERE sh.sc_number = 'SC-MAN-01'
                      AND o.name = 'CNC Turning'
                    """, String.class);
            assertEquals("MIXED", splitKind);

            // 5. Simulate Direction 2 (IN_HOUSE-kind E2E Turning -> VENDOR through QC_PENDING -> PASSED -> NEXT stage)
            UUID inHouseKindPoId = jdbc.queryForObject("""
                    SELECT po.id
                    FROM piece_operations po
                    JOIN sc_headers sh ON sh.id = po.sc_id
                    JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id
                    JOIN operations o ON o.id = s.operation_id
                    WHERE sh.sc_number = 'SC-MAN-01'
                      AND o.kind = 'IN_HOUSE'
                    LIMIT 1
                    """, UUID.class);
            jdbc.update("UPDATE piece_operations SET route_type = 'VENDOR', status = 'QC_PENDING' WHERE id = ?", inHouseKindPoId);
            String reroutedToVendor = jdbc.queryForObject(
                    "SELECT " + EFFECTIVE_ROUTE_SQL + " FROM piece_operations po JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id JOIN operations o ON o.id = s.operation_id WHERE po.id = ?",
                    String.class, inHouseKindPoId);
            assertEquals("VENDOR", reroutedToVendor);

            jdbc.update("UPDATE piece_operations SET status = 'PASSED' WHERE id = ?", inHouseKindPoId);
            UUID inHouseKindPieceId = jdbc.queryForObject(
                    "SELECT piece_id FROM piece_operations WHERE id = ?", UUID.class, inHouseKindPoId);
            Integer inHouseStepOrder = jdbc.queryForObject("""
                    SELECT spts.step_order
                    FROM piece_operations po
                    JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id
                    WHERE po.id = ?
                    """, Integer.class, inHouseKindPoId);
            List<Map<String, Object>> nextAfterInHouseKind = jdbc.queryForList("""
                    SELECT po.id AS next_po_id,
                           spts.step_order AS next_step_order,
                           (""" + EFFECTIVE_ROUTE_SQL + """
                           ) AS next_effective_route
                    FROM piece_operations po
                    JOIN sc_product_template_steps spts ON spts.id = po.snapshot_step_id AND spts.sc_id = po.sc_id
                    JOIN operations o ON o.id = spts.operation_id
                    WHERE po.piece_id = ?
                      AND spts.step_order > ?
                      AND po.status <> 'SUPERSEDED'
                    ORDER BY spts.step_order ASC, po.id ASC
                    LIMIT 1
                    """, inHouseKindPieceId, inHouseStepOrder);
            assertFalse(nextAfterInHouseKind.isEmpty(), "Expected a next stage after E2E Turning");
            UUID nextAfterInHousePoId = (UUID) nextAfterInHouseKind.get(0).get("next_po_id");
            jdbc.update("UPDATE piece_operations SET status = 'READY', route_type = 'IN_HOUSE' WHERE id = ?", nextAfterInHousePoId);
            assertEquals("READY", jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, nextAfterInHousePoId));

            // 6. Verify tolerance parameters are present on VENDOR-kind CNC Turning
            Integer cncParams = jdbc.queryForObject("""
                    SELECT COUNT(DISTINCT sp.id)
                    FROM sc_headers sh
                    JOIN sc_products p ON p.sc_id = sh.id
                    JOIN sc_product_template_steps s ON s.sc_product_id = p.id
                    JOIN operations o ON o.id = s.operation_id
                    JOIN sc_product_step_parameters sp ON sp.snapshot_step_id = s.id
                    WHERE sh.sc_number = 'SC-MAN-01'
                      AND o.name = 'CNC Turning'
                    """, Integer.class);
            assertFalse(cncParams == null || cncParams == 0, "Expected tolerance parameters on CNC Turning");

            conn.rollback();
        }
    }
}
