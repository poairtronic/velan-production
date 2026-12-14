package com.velan.production.dashboard;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class VendorDashboardRepositoryDbSmokeTests {

    @Test
    void runsVendorDashboardQueriesWithOpenPartialDc() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p39_ven", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID vendorId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID dcId = UUID.randomUUID();

            jdbc.update("INSERT INTO departments (id, code, name) VALUES (?, 'D1', 'Dept 1')", deptId);
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'U1', 'user1', 'h', 'E1', ?)",
                    userId, deptId);
            jdbc.update("INSERT INTO vendors (id, code, name) VALUES (?, 'V1', 'Vendor 1')", vendorId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-V1', 'MANUAL', 'ACTIVE', ?)",
                    scId, userId);
            jdbc.update("INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, status) VALUES (?, ?, ?, 'DC-V1', 5, 'PARTIAL')",
                    dcId, scId, vendorId);

            var bf = new StaticListableBeanFactory(Map.of("namedParameterJdbcTemplate", new NamedParameterJdbcTemplate(ds)));
            JdbcDashboardVendorRepository repo = new JdbcDashboardVendorRepository(bf.getBeanProvider(NamedParameterJdbcTemplate.class));
            DashboardFilter filter = new DashboardFilter(null, null, scId, null, null, null);

            assertEquals(1, repo.findOpenDcItems(filter, 50, 0).size());
            assertNotNull(repo.findReturnsAwaitingQc(filter, 50, 0));
            assertNotNull(repo.findOpenAttentionItems(filter, 50, 0));
        });
    }
}
