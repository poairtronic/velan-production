package com.velan.production.order.internal.infrastructure;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V024MigrationTests {

    @Test
    void v024AppliesConstraintsIndexesAndPermissionsInIsolatedSchema() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v024_test", (conn, schema) -> {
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

            // 1. Verify SC_EDIT and SC_START grants
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT r.name AS role_name, rp.permission AS perm "
                            + "FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
                            + "WHERE rp.permission IN ('SC_EDIT', 'SC_START')");

            Map<String, Set<String>> byRole = rows.stream().collect(Collectors.groupingBy(
                    m -> (String) m.get("role_name"),
                    Collectors.mapping(m -> (String) m.get("perm"), Collectors.toSet())));

            assertEquals(Set.of("SC_EDIT"), byRole.get("ADMIN"));
            assertEquals(Set.of("SC_EDIT", "SC_START"), byRole.get("PM"));
            for (String role : List.of("DESIGNER", "OPERATOR", "QC", "MANAGEMENT")) {
                assertTrue(byRole.getOrDefault(role, Set.of()).isEmpty(),
                        "Expected neither SC_EDIT nor SC_START for " + role);
            }

            // 2. Verify constraints and stricter indexes
            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);

                UUID deptId = UUID.randomUUID();
                UUID userId = UUID.randomUUID();
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D24', 'Dept 24')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'Admin 24', 'admin24', 'hash', 'EMP24', '" + deptId + "')");

                UUID poId = UUID.randomUUID();
                st.execute("INSERT INTO purchase_orders (id, po_number, source, created_by) "
                        + "VALUES ('" + poId + "', 'PO-100', 'MANUAL', '" + userId + "')");

                // Duplicate po_number differing only by case and surrounding spaces rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO purchase_orders (id, po_number, source, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', '  po-100 ', 'MANUAL', '" + userId + "')"));

                // PO cancel CHECK constraints
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'PO-BAD-1', 'MANUAL', 'UNKNOWN', '" + userId + "')"));
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO purchase_orders (id, po_number, source, status, cancel_reason, cancelled_by, cancelled_at, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'PO-BAD-2', 'MANUAL', 'CANCELLED', 'too short', '" + userId + "', NOW(), '" + userId + "')"));
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO purchase_orders (id, po_number, source, status, cancel_reason, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'PO-BAD-3', 'MANUAL', 'CANCELLED', 'Valid long cancellation reason', '" + userId + "')"));

                // Valid PO cancel accepted
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, cancel_reason, cancelled_by, cancelled_at, created_by) "
                        + "VALUES ('" + UUID.randomUUID() + "', 'PO-CANCEL-OK', 'MANUAL', 'CANCELLED', 'Customer cancelled order', '" + userId + "', NOW(), '" + userId + "')");

                // ACTIVE PO with non-null cancellation metadata rejected (other direction of chk_purchase_orders_cancelled)
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO purchase_orders (id, po_number, source, status, cancel_reason, cancelled_by, cancelled_at, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'PO-ACTIVE-BAD', 'MANUAL', 'ACTIVE', 'Should not be here', '" + userId + "', NOW(), '" + userId + "')"));

                UUID scId = UUID.randomUUID();
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-100', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");

                // Duplicate sc_number differing only by case and surrounding spaces rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', ' sc-100  ', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')"));

                // Product name uniqueness ignoring case and internal spaces
                UUID prodId = UUID.randomUUID();
                st.execute("INSERT INTO products (id, name) VALUES ('" + prodId + "', 'APG Gate Valve')");
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO products (id, name) VALUES ('" + UUID.randomUUID() + "', 'apg  gate\tvalve')"));

                // sc_products quantity > 150 rejected, <= 150 accepted
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + prodId + "', 151)"));

                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + prodId + "', 150)");
            }
        });
    }

    @Test
    void v024PreflightFailsWithClearErrorWhenViolatingDataExists() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v024_preflight", (conn, schema) -> {
            Flyway upToV023 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("023")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();
            upToV023.migrate();

            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
                st.execute("INSERT INTO products (id, name) VALUES ('" + UUID.randomUUID() + "', 'APG Valve')");
                st.execute("INSERT INTO products (id, name) VALUES ('" + UUID.randomUUID() + "', 'apgvalve')");
            }

            Flyway toV024 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();

            FlywayException ex = assertThrows(FlywayException.class, toV024::migrate);
            String fullMessage = collectMessages(ex);
            assertTrue(fullMessage.contains("V024 preflight failed") && fullMessage.contains("apgvalve"),
                    "Expected clear V024 preflight error mentioning offending product name, got: " + fullMessage);
        });
    }

    @Test
    void v024PreflightFailsForDuplicatePoNumberScNumberAndQuantityOver150() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();

        // 1. Duplicate po_number differing only by case/spaces
        assertPreflightFailure(cfg, "velan_v024_pf_po", st -> {
            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DP1', 'Dept P1')");
            st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                    + "VALUES ('" + userId + "', 'User P1', 'userp1', 'hash', 'EMPP1', '" + deptId + "')");
            st.execute("INSERT INTO purchase_orders (id, po_number, source, created_by) "
                    + "VALUES ('" + UUID.randomUUID() + "', 'PO-PF-1', 'MANUAL', '" + userId + "')");
            st.execute("INSERT INTO purchase_orders (id, po_number, source, created_by) "
                    + "VALUES ('" + UUID.randomUUID() + "', ' po-pf-1 ', 'MANUAL', '" + userId + "')");
        }, "po-pf-1");

        // 2. Duplicate sc_number differing only by case/spaces
        assertPreflightFailure(cfg, "velan_v024_pf_sc", st -> {
            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DP2', 'Dept P2')");
            st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                    + "VALUES ('" + userId + "', 'User P2', 'userp2', 'hash', 'EMPP2', '" + deptId + "')");
            st.execute("INSERT INTO sc_headers (id, sc_number, source, status, created_by) "
                    + "VALUES ('" + UUID.randomUUID() + "', 'SC-PF-1', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
            st.execute("INSERT INTO sc_headers (id, sc_number, source, status, created_by) "
                    + "VALUES ('" + UUID.randomUUID() + "', ' sc-pf-1 ', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
        }, "sc-pf-1");

        // 3. sc_products quantity > 150
        assertPreflightFailure(cfg, "velan_v024_pf_qty", st -> {
            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DP3', 'Dept P3')");
            st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                    + "VALUES ('" + userId + "', 'User P3', 'userp3', 'hash', 'EMPP3', '" + deptId + "')");
            st.execute("INSERT INTO sc_headers (id, sc_number, source, status, created_by) "
                    + "VALUES ('" + scId + "', 'SC-PF-QTY', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
            st.execute("INSERT INTO products (id, name) VALUES ('" + prodId + "', 'Prod PF Qty')");
            st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                    + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + prodId + "', 151)");
        }, "qty=151");
    }

    @FunctionalInterface
    private interface SqlSeeder {
        void seed(Statement st) throws SQLException;
    }

    private static void assertPreflightFailure(
            DatabaseTestSupport.DbConfig cfg,
            String prefix,
            SqlSeeder seeder,
            String expectedToken) throws Exception {
        DatabaseTestSupport.withIsolatedSchema(cfg, prefix, (conn, schema) -> {
            Flyway upToV023 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("023")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();
            upToV023.migrate();

            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
                seeder.seed(st);
            }

            Flyway toV024 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();

            FlywayException ex = assertThrows(FlywayException.class, toV024::migrate);
            String fullMessage = collectMessages(ex);
            assertTrue(fullMessage.contains("V024 preflight failed") && fullMessage.contains(expectedToken),
                    "Expected V024 preflight error containing '" + expectedToken + "', got: " + fullMessage);
        });
    }

    private static String collectMessages(Throwable t) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        while (cur != null) {
            if (cur.getMessage() != null) {
                sb.append(cur.getMessage()).append(" | ");
            }
            cur = cur.getCause();
        }
        return sb.toString();
    }
}
