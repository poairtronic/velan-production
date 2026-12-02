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
    void v025AppliesImportBatchesScopeDynamicConstraintsAndExtensionColumn() throws Exception {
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

            Integer batchColCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns "
                            + "WHERE table_schema = ? AND table_name = 'import_records' AND column_name = 'import_batch_id'",
                    Integer.class, schema);
            assertEquals(1, batchColCount);

            Integer extColCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns "
                            + "WHERE table_schema = ? AND table_name = 'products' AND column_name = 'is_extension'",
                    Integer.class, schema);
            assertEquals(1, extColCount);

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdId = UUID.randomUUID();
            UUID opId = UUID.randomUUID();
            UUID paramId = UUID.randomUUID();
            UUID stepId = UUID.randomUUID();
            UUID stepParamId = UUID.randomUUID();
            UUID previewBatchId = UUID.randomUUID();
            UUID committedBatchId = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D25', 'Dept 25')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'S25', 'Sec 25')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'Designer 25', 'des_v25', 'hash', 'EMP-V25', '" + deptId + "')");
                st.execute("INSERT INTO products (id, name, is_extension) VALUES ('" + prodId + "', 'Prod 25', FALSE)");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, created_by) "
                        + "VALUES ('" + poId + "', 'PO-V25', 'MANUAL', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-V25', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdId + "', '" + scId + "', '" + prodId + "', 10)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind) "
                        + "VALUES ('" + opId + "', 'OP-25', 'Turning', '" + secId + "', 'IN_HOUSE')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type) "
                        + "VALUES ('" + paramId + "', 'P-25', 'OD', 'DYNAMIC', 'NUMERIC')");
                st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) "
                        + "VALUES ('" + stepId + "', '" + scId + "', '" + scProdId + "', 3, 'OPERATION', '" + opId + "')");
                st.execute("INSERT INTO sc_product_step_parameters "
                        + "(id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id, code, name, kind, data_type, param_order) "
                        + "VALUES ('" + stepParamId + "', '" + scId + "', '" + scProdId + "', '" + stepId + "', '" + paramId
                        + "', 'P-25', 'OD', 'DYNAMIC', 'NUMERIC', 1)");

                // sc_product_dynamic_values: target < min rejected; target > max rejected; min <= target <= max accepted
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_product_dynamic_values "
                                + "(id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdId + "', '" + stepId + "', '" + stepParamId
                                + "', 10.0, 20.0, 9.5, '" + userId + "')"));

                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO sc_product_dynamic_values "
                                + "(id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdId + "', '" + stepId + "', '" + stepParamId
                                + "', 10.0, 20.0, 20.5, '" + userId + "')"));

                st.execute("INSERT INTO sc_product_dynamic_values "
                        + "(id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProdId + "', '" + stepId + "', '" + stepParamId
                        + "', 10.0, 20.0, 15.0, '" + userId + "')");

                // Valid PREVIEWED batch
                st.execute("INSERT INTO import_batches "
                        + "(id, source, scope_type, scope_id, file_name, file_sha256, file_size_bytes, status, total_rows, total_products, "
                        + "parsed_payload_json, summary_json, row_results_json, preview_expires_at, created_by) "
                        + "VALUES ('" + previewBatchId + "', 'EXCEL', 'SC', '" + scId + "', 'dyn.xlsx', repeat('a', 64), 1024, 'PREVIEWED', 2, 1, "
                        + "'{}'::jsonb, '{}'::jsonb, '[]'::jsonb, NOW() + interval '30 minutes', '" + userId + "')");

                // Invalid scope_type rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO import_batches "
                                + "(id, source, scope_type, scope_id, file_name, file_sha256, file_size_bytes, status, total_rows, total_products, "
                                + "parsed_payload_json, summary_json, row_results_json, preview_expires_at, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'EXCEL', 'GLOBAL', '" + scId + "', 'bad.xlsx', repeat('b', 64), 512, 'PREVIEWED', 1, 1, "
                                + "'{}'::jsonb, '{}'::jsonb, '[]'::jsonb, NOW(), '" + userId + "')"));

                // EXPIRED status rejected
                assertThrows(SQLException.class, () -> st.execute(
                        "INSERT INTO import_batches "
                                + "(id, source, scope_type, scope_id, file_name, file_sha256, file_size_bytes, status, total_rows, total_products, "
                                + "parsed_payload_json, summary_json, row_results_json, preview_expires_at, created_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', 'EXCEL', 'SC', '" + scId + "', 'exp.xlsx', repeat('c', 64), 512, 'EXPIRED', 1, 1, "
                                + "'{}'::jsonb, '{}'::jsonb, '[]'::jsonb, NOW(), '" + userId + "')"));

                // Valid COMMITTED batch
                st.execute("INSERT INTO import_batches "
                        + "(id, source, scope_type, scope_id, file_name, file_sha256, file_size_bytes, status, total_rows, total_products, "
                        + "succeeded_products, failed_products, parsed_payload_json, summary_json, row_results_json, "
                        + "preview_expires_at, created_by, committed_by, committed_at) "
                        + "VALUES ('" + committedBatchId + "', 'EXCEL', 'PO', '" + poId + "', 'ok.xlsx', repeat('d', 64), 2048, 'COMMITTED', 2, 1, 1, 0, "
                        + "NULL, '{}'::jsonb, '[]'::jsonb, NOW() + interval '30 minutes', '" + userId + "', '" + userId + "', NOW())");

                st.execute("INSERT INTO import_records (id, sc_id, source, file_id, imported_by, import_batch_id) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', 'EXCEL', NULL, '" + userId + "', '" + committedBatchId + "')");
            }

            Integer idxCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = ? "
                            + "AND indexname IN ('idx_import_batches_status_expires', 'idx_import_batches_scope', "
                            + "'idx_import_batches_created_by_created_at', 'idx_import_batches_created_at', "
                            + "'idx_import_records_import_batch_id')",
                    Integer.class, schema);
            assertTrue(idxCount == 5);
        });
    }
}
