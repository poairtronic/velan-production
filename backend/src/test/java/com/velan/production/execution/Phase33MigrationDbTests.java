package com.velan.production.execution;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase33MigrationDbTests {

    @Test
    void v038AppliesAndGrantsOperationControlToPmOnly() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p33_mig", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            List<String> roles = jdbc.queryForList(
                    """
                    SELECT r.name
                    FROM role_permissions rp
                    JOIN roles r ON r.id = rp.role_id
                    WHERE rp.permission = 'OPERATION_CONTROL'
                    ORDER BY r.name
                    """,
                    String.class);
            assertEquals(List.of("PM"), roles);
        });
    }
}
