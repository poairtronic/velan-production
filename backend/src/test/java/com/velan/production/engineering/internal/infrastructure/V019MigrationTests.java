package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V019MigrationTests {

    @Test
    void v019SeedsSixUnitsAndMasterDataRolePermissions() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v019_test", (conn, schema) -> {
            DatabaseTestSupport.migrateSchema(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            List<String> unitCodes = jdbc.queryForList("SELECT code FROM units ORDER BY code", String.class);
            assertEquals(Set.of("mm", "µm", "HRC", "deg", "bar", "kg"), Set.copyOf(unitCodes));

            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT r.name AS role_name, rp.permission AS perm "
                            + "FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
                            + "WHERE rp.permission IN ('MASTER_DATA_MANAGE', 'MASTER_DATA_VIEW')");

            Map<String, Set<String>> byRole = rows.stream().collect(Collectors.groupingBy(
                    m -> (String) m.get("role_name"),
                    Collectors.mapping(m -> (String) m.get("perm"), Collectors.toSet())));

            assertEquals(Set.of("MASTER_DATA_MANAGE", "MASTER_DATA_VIEW"), byRole.get("ADMIN"));
            for (String nonAdmin : List.of("PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
                assertEquals(Set.of("MASTER_DATA_VIEW"), byRole.get(nonAdmin),
                        "Expected VIEW only for " + nonAdmin);
            }
            assertTrue(byRole.size() == 6);
        });
    }
}
