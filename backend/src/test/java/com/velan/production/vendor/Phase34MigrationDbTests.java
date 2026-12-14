package com.velan.production.vendor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase34MigrationDbTests {

    @Test
    void v039AppliesAfterV038() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_mig1", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            Integer count = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM flyway_schema_history WHERE version IN ('038', '039') AND success = TRUE",
                    Integer.class);
            assertEquals(2, count);
        });
    }

    @Test
    void statusCheckAcceptsSixValuesAndRejectsOthers() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_mig2", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "m2");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "m2");
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-M2", "ACTIVE");
            UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V-M2", "Vendor M2", true);

            for (String st : List.of("NOT_RECEIVED", "OPEN", "PARTIAL", "RECEIVED", "SHORT_CLOSED", "CANCELLED")) {
                jdbc.update(
                        "INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, quantity_received, status, source) VALUES (?, ?, ?, ?, 2, 0, ?, 'MANUAL')",
                        UUID.randomUUID(), sc, vendor, "DC-" + st, st);
            }
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, quantity_received, status, source) VALUES (?, ?, ?, 'DC-BAD', 2, 0, 'INVALID', 'MANUAL')",
                    UUID.randomUUID(), sc, vendor));
        });
    }

    @Test
    void quantityReceivedLteSentCheckAndPartialUniqueRmDcId() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_mig3", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            UUID sec = Phase34DbTestFixtures.seedSection(jdbc, "m3");
            UUID pm = Phase34DbTestFixtures.seedUser(jdbc, sec, "m3");
            UUID sc = Phase34DbTestFixtures.seedSc(jdbc, pm, "SC-M3", "ACTIVE");
            UUID vOp = Phase34DbTestFixtures.seedOperation(jdbc, sec, "VOP", "VENDOR");
            UUID prod = Phase34DbTestFixtures.seedScProduct(jdbc, sc, "Shaft", 2);
            UUID step = Phase34DbTestFixtures.seedStep(jdbc, sc, prod, 1, vOp, null);
            UUID vendor = Phase34DbTestFixtures.seedVendor(jdbc, "V-M3", "Vendor M3", true);

            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, quantity_received, status, source) VALUES (?, ?, ?, 'DC-OVER', 2, 3, 'OPEN', 'MANUAL')",
                    UUID.randomUUID(), sc, vendor));

            jdbc.update(
                    "INSERT INTO vendor_dc_trackers (id, sc_id, sc_product_id, snapshot_step_id, vendor_id, dc_number, quantity_sent, quantity_received, status, source, rm_dc_id, rm_dc_line_key) VALUES (?, ?, ?, ?, ?, 'DC-RM-1', 2, 0, 'OPEN', 'RM', 'RM-100', 'line-1')",
                    UUID.randomUUID(), sc, prod, step, vendor);
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO vendor_dc_trackers (id, sc_id, sc_product_id, snapshot_step_id, vendor_id, dc_number, quantity_sent, quantity_received, status, source, rm_dc_id, rm_dc_line_key) VALUES (?, ?, ?, ?, ?, 'DC-RM-2', 2, 0, 'OPEN', 'RM', 'RM-100', 'line-1')",
                    UUID.randomUUID(), sc, prod, step, vendor));
        });
    }

    @Test
    void grantsPmVendorDcManageQcPmVendorReturnTagQcTrackingViewAndRevokesOperator() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p34_mig4", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            List<String> manageRoles = jdbc.queryForList(
                    "SELECT r.name FROM role_permissions rp JOIN roles r ON r.id = rp.role_id WHERE rp.permission = 'VENDOR_DC_MANAGE' ORDER BY r.name",
                    String.class);
            assertEquals(List.of("PM"), manageRoles);

            List<String> tagRoles = jdbc.queryForList(
                    "SELECT r.name FROM role_permissions rp JOIN roles r ON r.id = rp.role_id WHERE rp.permission = 'VENDOR_RETURN_TAG' ORDER BY r.name",
                    String.class);
            assertEquals(List.of("PM", "QC"), tagRoles);
            assertFalse(tagRoles.contains("OPERATOR"));

            List<String> viewRoles = jdbc.queryForList(
                    "SELECT r.name FROM role_permissions rp JOIN roles r ON r.id = rp.role_id WHERE rp.permission = 'VENDOR_TRACKING_VIEW' ORDER BY r.name",
                    String.class);
            assertTrue(viewRoles.contains("QC"));
        });
    }
}
