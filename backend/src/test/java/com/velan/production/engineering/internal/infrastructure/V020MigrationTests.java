package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class V020MigrationTests {

    @Test
    void v020CreatesCaseInsensitiveUniqueIndexesOnAllSixMasterTables() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v020_test", (conn, schema) -> {
            DatabaseTestSupport.migrateSchema(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            List<String> indexes = jdbc.queryForList(
                    "SELECT indexname FROM pg_indexes WHERE schemaname = ? AND indexname IN ("
                            + "'uq_units_code_lower', 'uq_parameters_code_lower', 'uq_checklists_code_lower', "
                            + "'uq_operations_code_lower', 'uq_machines_code_lower', 'uq_vendors_code_lower')",
                    String.class, schema);

            assertEquals(Set.of(
                    "uq_units_code_lower",
                    "uq_parameters_code_lower",
                    "uq_checklists_code_lower",
                    "uq_operations_code_lower",
                    "uq_machines_code_lower",
                    "uq_vendors_code_lower"), Set.copyOf(indexes));

            // Seeded 'mm' blocks 'MM' at DB level too
            assertThrows(DuplicateKeyException.class, () -> jdbc.update(
                    "INSERT INTO units (id, code, name) VALUES (?, 'MM', 'Upper MM')",
                    UUID.randomUUID()));
        });
    }
}
