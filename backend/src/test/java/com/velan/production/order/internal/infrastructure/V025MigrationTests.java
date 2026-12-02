package com.velan.production.order.internal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class V025MigrationTests {

    @Test
    void v025AppliesImportBatchesTableConstraintsIndexesAndImportRecordsColumn() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v025_test", (conn, schema) -> {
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
            conn.setSchema(schema);

            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            Integer batchTableCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables "
                            + "WHERE table_schema = ? AND table_name = 'import_batches'",
                    Integer.class, schema);
            assertEquals(1, batchTableCount);

            Integer colCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns "
                            + "WHERE table_schema = ? AND table_name = 'import_records' AND column_name = 'import_batch_id'",
                    Integer.class, schema);
            assertEquals(1, colCount);

            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID previewBatchId = UUID.randomUUID();
            UUID committedBatchId = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D25', 'Dept 25')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM 25', 'pm_v25', 'hash', 'EMP-V25', '" + deptId + "')");

                // Valid PREVIEWED batch
                st.execute("INSERT INTO import_batches "
                        + "(id, source, file_name, file_sha256, file_size_bytes, status, total_rows, total_size_cards, "
                        + "parsed_payload_json, summary_json, row_results_json, preview_expires_at, created_by) "
                        + "VALUES ('" + previewBatchId + "', 'EXCEL', 'test.xlsx', repeat('a', 64), 1024, 'PREVIEWED', 2, 1, "
                        + "'{}'::jsonb, '{}'::jsonb, '[]'::jsonb, NOW() + interval '30 minutes', '" + userId + "')");

                // EXPIRED status must be rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO import_batches "
                                + "(id, source, file_name, file_sha256, file_size_bytes, status, total_rows, total_size_cards, "
                                + "parsed_payload_json, summary_json, row_results_json, preview_expires_at, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'EXCEL', 'exp.xlsx', repeat('b', 64), 512, 'EXPIRED', 1, 1, "
                                + "'{}'::jsonb, '{}'::jsonb, '[]'::jsonb, NOW(), '" + userId + "')"));

                // PREVIEWED with NULL parsed_payload_json must be rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO import_batches "
                                + "(id, source, file_name, file_sha256, file_size_bytes, status, total_rows, total_size_cards, "
                                + "parsed_payload_json, summary_json, row_results_json, preview_expires_at, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'EXCEL', 'null.xlsx', repeat('c', 64), 512, 'PREVIEWED', 1, 1, "
                                + "NULL, '{}'::jsonb, '[]'::jsonb, NOW() + interval '30 minutes', '" + userId + "')"));

                // COMMITTED without committed_by/committed_at must be rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO import_batches "
                                + "(id, source, file_name, file_sha256, file_size_bytes, status, total_rows, total_size_cards, "
                                + "parsed_payload_json, summary_json, row_results_json, preview_expires_at, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'EXCEL', 'bad.xlsx', repeat('d', 64), 512, 'COMMITTED', 1, 1, "
                                + "NULL, '{}'::jsonb, '[]'::jsonb, NOW() + interval '30 minutes', '" + userId + "')"));

                // Valid COMMITTED batch with NULL parsed_payload_json
                st.execute("INSERT INTO import_batches "
                        + "(id, source, file_name, file_sha256, file_size_bytes, status, total_rows, total_size_cards, "
                        + "succeeded_size_cards, failed_size_cards, parsed_payload_json, summary_json, row_results_json, "
                        + "preview_expires_at, created_by, committed_by, committed_at) "
                        + "VALUES ('" + committedBatchId + "', 'EXCEL', 'ok.xlsx', repeat('e', 64), 2048, 'COMMITTED', 2, 1, 1, 0, "
                        + "NULL, '{}'::jsonb, '[]'::jsonb, NOW() + interval '30 minutes', '" + userId + "', '" + userId + "', NOW())");

                // import_records links to import_batches
                st.execute("INSERT INTO import_records (id, sc_id, source, file_id, imported_by, import_batch_id) "
                        + "VALUES ('" + UUID.randomUUID() + "', NULL, 'EXCEL', NULL, '" + userId + "', '" + committedBatchId + "')");
            }

            Integer idxCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = ? "
                            + "AND indexname IN ('idx_import_batches_status_expires', 'idx_import_batches_created_by_created_at', "
                            + "'idx_import_batches_created_at', 'idx_import_records_import_batch_id')",
                    Integer.class, schema);
            assertTrue(idxCount == 4);
        });
    }
}
