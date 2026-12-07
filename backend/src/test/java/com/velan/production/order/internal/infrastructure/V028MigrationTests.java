package com.velan.production.order.internal.infrastructure;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V028MigrationTests {

    @Test
    void v028PreflightFailsWhenPiecesHasRows() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v028_pre_test", (conn, schema) -> {
            Flyway upTo27 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("027")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();
            upTo27.migrate();

            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
                UUID deptId = UUID.randomUUID();
                UUID userId = UUID.randomUUID();
                UUID prodId = UUID.randomUUID();
                UUID poId = UUID.randomUUID();
                UUID scId = UUID.randomUUID();
                UUID scProdId = UUID.randomUUID();
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D28', 'Dept')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'U', 'u28', 'h', 'E28', '" + deptId + "')");
                st.execute("INSERT INTO products (id, name) VALUES ('" + prodId + "', 'Prod28')");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, created_by) "
                        + "VALUES ('" + poId + "', 'PO28', 'MANUAL', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC28', '" + poId + "', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdId + "', '" + scId + "', '" + prodId + "', 1)");
                st.execute("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, status) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdId + "', 'OLD-1', 'AWAITING_MATERIAL')");
            }

            Flyway to28 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .load();
            FlywayException ex = assertThrows(FlywayException.class, to28::migrate);
            assertTrue(ex.getMessage().contains("V028 preflight failed")
                    || (ex.getCause() != null && ex.getCause().getMessage().contains("V028 preflight failed")));
        });
    }

    @Test
    void v028AppliesConstraintsAndIndexInIsolatedSchema() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v028_test", (conn, schema) -> {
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
            Integer idxCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = ? AND tablename = 'piece_operations' "
                            + "AND indexname = 'idx_piece_operations_sc_status'",
                    Integer.class, schema);
            assertEquals(1, idxCount);

            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
                UUID deptId = UUID.randomUUID();
                UUID userId = UUID.randomUUID();
                UUID prodId = UUID.randomUUID();
                UUID poId = UUID.randomUUID();
                UUID scId = UUID.randomUUID();
                UUID scProdId = UUID.randomUUID();
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D28B', 'Dept')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'U', 'u28b', 'h', 'E28B', '" + deptId + "')");
                st.execute("INSERT INTO products (id, name) VALUES ('" + prodId + "', 'Prod28B')");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, created_by) "
                        + "VALUES ('" + poId + "', 'PO28B', 'MANUAL', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC28B', '" + poId + "', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdId + "', '" + scId + "', '" + prodId + "', 2)");

                String label219 = "S".repeat(64) + "/" + "P".repeat(150) + "/001";
                assertEquals(219, label219.length());
                st.execute("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdId + "', 1, '" + label219 + "', 'CANCELLED')");

                // Duplicate (sc_product_id, serial_no) rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdId + "', 1, 'OTHER-1', 'AWAITING_MATERIAL')"));

                // serial_no 0 rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdId + "', 0, 'OTHER-0', 'AWAITING_MATERIAL')"));
            }
        });
    }
}
