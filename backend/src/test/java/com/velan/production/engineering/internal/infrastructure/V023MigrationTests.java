package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V023MigrationTests {

    @Test
    void v023EnforcesTemplateConstraintsSeedsPermissionsAndValidatesFlyway() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v023_test", (conn, schema) -> {
            Flyway flyway = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();
            flyway.migrate();
            flyway.validate();

            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            // 1. Verify seeded permissions for all 6 roles
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT r.name AS role_name, rp.permission AS perm "
                            + "FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
                            + "WHERE rp.permission IN ('TEMPLATE_VIEW', 'TEMPLATE_MANAGE', 'TEMPLATE_DEACTIVATE')");

            Map<String, Set<String>> byRole = rows.stream().collect(Collectors.groupingBy(
                    m -> (String) m.get("role_name"),
                    Collectors.mapping(m -> (String) m.get("perm"), Collectors.toSet())));

            assertEquals(Set.of("TEMPLATE_VIEW", "TEMPLATE_MANAGE", "TEMPLATE_DEACTIVATE"), byRole.get("ADMIN"));
            assertEquals(Set.of("TEMPLATE_VIEW", "TEMPLATE_MANAGE"), byRole.get("PM"));
            for (String role : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
                assertEquals(Set.of("TEMPLATE_VIEW"), byRole.get(role), "Expected TEMPLATE_VIEW only for " + role);
            }

            // 2. Verify DB constraints on process_templates and process_template_steps
            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);

                UUID secId = UUID.randomUUID();
                UUID opId = UUID.randomUUID();
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'SEC1', 'Section 1')");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind) "
                        + "VALUES ('" + opId + "', 'OP1', 'Cutting', '" + secId + "', 'IN_HOUSE')");

                UUID tpl1 = UUID.randomUUID();
                st.execute("INSERT INTO process_templates (id, code, name, status, active) "
                        + "VALUES ('" + tpl1 + "', 'TPL-1', 'APG Jet Press', 'DRAFT', FALSE)");

                // Case-insensitive duplicate name rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO process_templates (id, code, name, status, active) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'TPL-2', '  apg jet press ', 'DRAFT', FALSE)"));

                // Case-insensitive duplicate code rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO process_templates (id, code, name, status, active) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'tpl-1', 'Other Template', 'DRAFT', FALSE)"));

                // Invalid status rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO process_templates (id, code, name, status, active) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'TPL-3', 'Bad Status', 'UNKNOWN', FALSE)"));

                // active/status mismatch rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO process_templates (id, code, name, status, active) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'TPL-4', 'Mismatch', 'DRAFT', TRUE)"));

                // Same operation allowed twice at different positions
                st.execute("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + tpl1 + "', 1, 'OPERATION', '" + opId + "')");
                st.execute("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + tpl1 + "', 2, 'OPERATION', '" + opId + "')");

                // Duplicate position rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + tpl1 + "', 2, 'OPERATION', '" + opId + "')"));

                // Position < 1 rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + tpl1 + "', 0, 'OPERATION', '" + opId + "')"));

                assertTrue(true);
            }
        });
    }
}
