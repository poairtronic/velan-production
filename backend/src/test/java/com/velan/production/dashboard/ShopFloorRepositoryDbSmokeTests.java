package com.velan.production.dashboard;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ShopFloorRepositoryDbSmokeTests {

    @Test
    void runsAllShopFloorQueriesWithSeededInHouseAndVendorPartialDc() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p39_sf", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID opIn = UUID.randomUUID();
            UUID opVen = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdId = UUID.randomUUID();
            UUID stepIn = UUID.randomUUID();
            UUID stepVen = UUID.randomUUID();
            UUID pieceIn = UUID.randomUUID();
            UUID pieceVen = UUID.randomUUID();
            UUID vendorId = UUID.randomUUID();
            UUID dcId = UUID.randomUUID();
            UUID openDcId = UUID.randomUUID();

            jdbc.update("INSERT INTO departments (id, code, name) VALUES (?, 'D1', 'Dept 1')", deptId);
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'S1', 'Sec 1')", secId);
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Op One', 'op1', 'hash', 'EMP-1', ?)",
                    userId, deptId);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP_IN', 'Turn', ?, 'IN_HOUSE')", opIn, secId);
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP_VEN', 'Coat', ?, 'VENDOR')", opVen, secId);
            jdbc.update("INSERT INTO products (id, name) VALUES (?, 'Valve')", prodId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-1', 'MANUAL', 'ACTIVE', ?)", scId, userId);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)", scProdId, scId, prodId);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)",
                    stepIn, scId, scProdId, opIn);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 2, 'OPERATION', ?)",
                    stepVen, scId, scProdId, opVen);

            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, 'SN-1', 1, 'IN_PRODUCTION')",
                    pieceIn, scId, scProdId);
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, 'SN-2', 2, 'IN_PRODUCTION')",
                    pieceVen, scId, scProdId);

            jdbc.update("INSERT INTO vendors (id, code, name) VALUES (?, 'V1', 'Vendor 1')", vendorId);
            jdbc.update("INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, status) VALUES (?, ?, ?, 'DC-1', 2, 'PARTIAL')",
                    dcId, scId, vendorId);
            jdbc.update("INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, status) VALUES (?, ?, ?, 'DC-2', 3, 'OPEN')",
                    openDcId, scId, vendorId);

            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, status, scheduled_operator_id) VALUES (?, ?, ?, ?, 'PENDING', ?)",
                    UUID.randomUUID(), scId, pieceIn, stepIn, userId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, status, vendor_dc_tracker_id) VALUES (?, ?, ?, ?, 'PENDING', ?)",
                    UUID.randomUUID(), scId, pieceVen, stepVen, dcId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, status, vendor_dc_tracker_id) VALUES (?, ?, ?, ?, 'PENDING', ?)",
                    UUID.randomUUID(), scId, pieceIn, stepVen, openDcId);

            var beanFactory = new org.springframework.beans.factory.support.StaticListableBeanFactory(
                    java.util.Map.of("namedParameterJdbcTemplate", new NamedParameterJdbcTemplate(ds)));
            JdbcDashboardShopFloorRepository repo = new JdbcDashboardShopFloorRepository(
                    beanFactory.getBeanProvider(NamedParameterJdbcTemplate.class));
            DashboardFilter filter = new DashboardFilter(null, null, scId, null, null, null);

            assertEquals(2, repo.findActivePiecesWithOperations(filter).size());
            assertEquals(3L, repo.findUntaggedOpenDcQuantities(filter).values().stream().mapToLong(Long::longValue).sum());
            assertNotNull(repo.findMachineLoads(filter));
            assertEquals(1, repo.findOperatorLoads(filter, null).size());
            assertEquals(0L, repo.findTurnaroundSummary(filter, null).sampleCount());
        });
    }
}
