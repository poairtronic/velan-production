package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase35MigrationDbTests {

    @Test
    void v040AppliesAfterV039() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p35_mig1", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM flyway_schema_history WHERE version IN ('038', '039', '040') AND success = TRUE",
                    Integer.class);
            assertEquals(3, count);
        });
    }

    @Test
    void multiLineRmDcAndSplitSetAllowedWhileManualDcNumberRemainsUnique() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p35_mig2", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "p35m2");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "p35m2");
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-P35-M2", "ACTIVE");
            UUID p1 = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Flange", 4);
            UUID p2 = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Spindle", 8);
            UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
            UUID s1 = Phase34DbTestFixtures.seedStep(jdbc, sc, p1, 1, vOp, null);
            UUID s2 = Phase34DbTestFixtures.seedStep(jdbc, sc, p2, 1, vOp, null);
            UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V-P35-M2", "Vendor P35 M2", true);

            // Multi-line RM DC sharing (vendor_id, dc_number) and rm_dc_id
            jdbc.update("""
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, sc_product_id, snapshot_step_id, vendor_id, dc_number, quantity_sent, quantity_received,
                        status, source, rm_dc_id, rm_dc_line_key, rm_received_qty, rm_return_status
                    ) VALUES (?, ?, ?, ?, ?, 'SDC/2026/0201', 4, 0, 'NOT_RECEIVED', 'RM', 'rm-dc-201', 'line-1', 2, 'PARTIAL')
                    """, UUID.randomUUID(), sc, p1, s1, vendor);
            jdbc.update("""
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, sc_product_id, snapshot_step_id, vendor_id, dc_number, quantity_sent, quantity_received,
                        status, source, rm_dc_id, rm_dc_line_key, rm_received_qty, rm_return_status
                    ) VALUES (?, ?, ?, ?, ?, 'SDC/2026/0201', 8, 0, 'NOT_RECEIVED', 'RM', 'rm-dc-201', 'line-2', 0, 'NOT_RECEIVED')
                    """, UUID.randomUUID(), sc, p2, s2, vendor);

            // Split set sharing (rm_dc_id, rm_dc_line_key) across distinct sc_product_id
            jdbc.update("""
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, sc_product_id, snapshot_step_id, vendor_id, dc_number, quantity_sent, quantity_received,
                        status, source, rm_dc_id, rm_dc_line_key, rm_received_qty, rm_return_status
                    ) VALUES (?, ?, ?, ?, ?, 'SDC/2026/0202', 6, 0, 'NOT_RECEIVED', 'RM', 'rm-dc-202', 'set-line', 4, 'PARTIAL')
                    """, UUID.randomUUID(), sc, p1, s1, vendor);
            jdbc.update("""
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, sc_product_id, snapshot_step_id, vendor_id, dc_number, quantity_sent, quantity_received,
                        status, source, rm_dc_id, rm_dc_line_key, rm_received_qty, rm_return_status
                    ) VALUES (?, ?, ?, ?, ?, 'SDC/2026/0202', 4, 0, 'NOT_RECEIVED', 'RM', 'rm-dc-202', 'set-line', 4, 'PARTIAL')
                    """, UUID.randomUUID(), sc, p2, s2, vendor);

            // Duplicate (rm_dc_id, rm_dc_line_key, sc_product_id) rejected
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, sc_product_id, vendor_id, dc_number, quantity_sent, quantity_received,
                        status, source, rm_dc_id, rm_dc_line_key, rm_received_qty, rm_return_status
                    ) VALUES (?, ?, ?, ?, 'SDC/2026/0201', 4, 0, 'NOT_RECEIVED', 'RM', 'rm-dc-201', 'line-1', 0, 'NOT_RECEIVED')
                    """, UUID.randomUUID(), sc, p1, vendor));

            // MANUAL (vendor_id, dc_number) remains unique
            jdbc.update("""
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, sc_product_id, vendor_id, dc_number, quantity_sent, quantity_received, status, source
                    ) VALUES (?, ?, ?, ?, 'MAN-1', 2, 0, 'OPEN', 'MANUAL')
                    """, UUID.randomUUID(), sc, p1, vendor);
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, sc_product_id, vendor_id, dc_number, quantity_sent, quantity_received, status, source
                    ) VALUES (?, ?, ?, ?, 'MAN-1', 2, 0, 'OPEN', 'MANUAL')
                    """, UUID.randomUUID(), sc, p2, vendor));
        });
    }

    @Test
    void rmKeyChecksAndCutoverColumnWork() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p35_mig3", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "p35m3");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "p35m3");
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-P35-M3", "ACTIVE");
            UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V-P35-M3", "Vendor P35 M3", true);

            // RM without rm_dc_line_key rejected
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, vendor_id, dc_number, quantity_sent, quantity_received, status, source, rm_dc_id
                    ) VALUES (?, ?, ?, 'SDC/BAD', 2, 0, 'NOT_RECEIVED', 'RM', 'rm-dc-bad')
                    """, UUID.randomUUID(), sc, vendor));

            // Negative rm_received_qty rejected
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    INSERT INTO vendor_dc_trackers (
                        id, sc_id, vendor_id, dc_number, quantity_sent, quantity_received,
                        status, source, rm_dc_id, rm_dc_line_key, rm_received_qty
                    ) VALUES (?, ?, ?, 'SDC/BAD2', 2, 0, 'NOT_RECEIVED', 'RM', 'rm-dc-bad2', 'l1', -1)
                    """, UUID.randomUUID(), sc, vendor));

            Instant cutover = Instant.parse("2026-12-01T00:00:00Z");
            jdbc.update("""
                    INSERT INTO rm_sync_cursors (entity_type, vendor_dc_cutover_at)
                    VALUES ('VENDOR_DC', ?)
                    ON CONFLICT (entity_type) DO UPDATE SET vendor_dc_cutover_at = EXCLUDED.vendor_dc_cutover_at
                    """, Timestamp.from(cutover));
            Timestamp persisted = jdbc.queryForObject(
                    "SELECT vendor_dc_cutover_at FROM rm_sync_cursors WHERE entity_type = 'VENDOR_DC'",
                    Timestamp.class);
            assertNotNull(persisted);
            assertEquals(cutover, persisted.toInstant());
        });
    }
}
