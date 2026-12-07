package com.velan.production.engineering.internal.infrastructure;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V029MigrationTests {

    @Test
    void preflightFailsWhenDrawingDocumentsNotEmpty() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v029_preflight", (conn, schema) -> {
            Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("028")
                    .load()
                    .migrate();

            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID fileId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID deptId = UUID.randomUUID();
            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D29', 'Dept 29')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'U29', 'u29', 'h', 'EMP-29', '" + deptId + "')");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-29', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-29', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) "
                        + "VALUES ('" + fileId + "', '" + scId + "', 'sc/" + scId + "/drawings/a.pdf', 'a.pdf', 'application/pdf', 10, '"
                        + "0".repeat(64) + "', '" + userId + "')");
                st.execute("INSERT INTO drawing_documents (id, sc_id, kind, file_id, created_by) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', 'SC_DRAWING', '" + fileId + "', '" + userId + "')");
            }

            Flyway v029 = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("029")
                    .load();

            FlywayException ex = assertThrows(FlywayException.class, v029::migrate);
            assertTrue(ex.getMessage().contains("V029 preflight failed") || ex.getCause().getMessage().contains("V029 preflight failed"));
        });
    }

    @Test
    void v029AddsColumnsConstraintsIndexesAndDrawingViewGrantsSafely() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v029_apply", (conn, schema) -> {
            Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("028")
                    .load()
                    .migrate();

            var result = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("029")
                    .load()
                    .migrate();
            assertEquals(1, result.migrationsExecuted);

            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);

                // Verify all 3 partial indexes exist
                Set<String> indexes = new HashSet<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT indexname FROM pg_indexes WHERE schemaname = ? AND tablename = 'drawing_documents'")) {
                    ps.setString(1, schema);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            indexes.add(rs.getString(1));
                        }
                    }
                }
                assertTrue(indexes.contains("idx_drawing_documents_sc_product_current"));
                assertTrue(indexes.contains("idx_drawing_documents_product_current"));
                assertTrue(indexes.contains("idx_drawing_documents_superseded_by"));

                // Verify DRAWING_VIEW is held by all 6 roles
                Set<String> rolesWithDrawingView = new HashSet<>();
                try (ResultSet rs = st.executeQuery("""
                        SELECT r.name
                        FROM role_permissions rp
                        JOIN roles r ON r.id = rp.role_id
                        WHERE rp.permission = 'DRAWING_VIEW'
                        """)) {
                    while (rs.next()) {
                        rolesWithDrawingView.add(rs.getString(1));
                    }
                }
                assertEquals(Set.of("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT"), rolesWithDrawingView);

                // Verify defaults & chk_drawing_documents_superseded_state
                UUID poId = UUID.randomUUID();
                UUID scId = UUID.randomUUID();
                UUID fileId1 = UUID.randomUUID();
                UUID fileId2 = UUID.randomUUID();
                UUID userId = UUID.randomUUID();
                UUID deptId = UUID.randomUUID();
                UUID d1 = UUID.randomUUID();
                UUID d2 = UUID.randomUUID();

                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D29B', 'Dept 29B')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'U29B', 'u29b', 'h', 'EMP-29B', '" + deptId + "')");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-29B', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-29B', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) "
                        + "VALUES ('" + fileId1 + "', '" + scId + "', 'sc/" + scId + "/drawings/1.pdf', '1.pdf', 'application/pdf', 10, '" + "0".repeat(64) + "', '" + userId + "')");
                st.execute("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) "
                        + "VALUES ('" + fileId2 + "', '" + scId + "', 'sc/" + scId + "/drawings/2.pdf', '2.pdf', 'application/pdf', 10, '" + "0".repeat(64) + "', '" + userId + "')");

                // Valid current row using defaults
                st.execute("INSERT INTO drawing_documents (id, sc_id, kind, file_id, created_by) "
                        + "VALUES ('" + d1 + "', '" + scId + "', 'SC_DRAWING', '" + fileId1 + "', '" + userId + "')");
                try (ResultSet rs = st.executeQuery("SELECT is_current, version_no, superseded_at FROM drawing_documents WHERE id = '" + d1 + "'")) {
                    assertTrue(rs.next());
                    assertTrue(rs.getBoolean("is_current"));
                    assertEquals(1, rs.getInt("version_no"));
                    assertTrue(rs.getTimestamp("superseded_at") == null);
                }

                // Valid superseded row
                st.execute("INSERT INTO drawing_documents (id, sc_id, kind, file_id, created_by, is_current, version_no, superseded_at, superseded_by) "
                        + "VALUES ('" + d2 + "', '" + scId + "', 'SC_DRAWING', '" + fileId2 + "', '" + userId + "', FALSE, 1, NOW(), '" + userId + "')");

                // Invalid: is_current = TRUE with non-null superseded_at
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO drawing_documents (id, sc_id, kind, file_id, created_by, is_current, superseded_at) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', 'SC_DRAWING', '" + fileId1 + "', '" + userId + "', TRUE, NOW())"));

                // Invalid: is_current = FALSE with null superseded_at
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO drawing_documents (id, sc_id, kind, file_id, created_by, is_current, superseded_at) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', 'SC_DRAWING', '" + fileId1 + "', '" + userId + "', FALSE, NULL)"));
            }
        });
    }
}
