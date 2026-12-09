package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Phase 29.8 DB gate: verifies that V035 adds the Phase 29 execution columns,
 * indexes, statuses and the source-exception link, and that the isolated schema
 * is migrated only to V035 (V036 belongs to Phase 30).
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase29MigrationDbTests {

    private void runWithV035Schema(String prefix, java.util.function.Consumer<DataSource> testBody) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, prefix, (conn, schema) -> {
            Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("35")
                    .validateOnMigrate(false)
                    .load()
                    .migrate();
            useSchema(conn, schema);
            testBody.accept(new SingleConnectionDataSource(conn, true));
        });
    }

    private static void useSchema(Connection conn, String schema) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute("SET search_path TO " + schema);
        }
    }

    @Test
    void v035MigratesTo35AndDoesNotApplyV036() throws Exception {
        runWithV035Schema("velan_p298_mig", ds -> {
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            Integer latestVersion = jdbc.queryForObject(
                    "SELECT MAX(version::int) FROM flyway_schema_history WHERE success = TRUE", Integer.class);
            assertEquals(35, latestVersion,
                    "Gate schemas must stop at V035; V036/Phase 30 is verified separately");

            Integer v036ColumnCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns "
                            + "WHERE table_schema = current_schema() AND table_name = 'qc_exceptions' "
                            + "AND column_name = 'replacement_piece_id'",
                    Integer.class);
            assertEquals(0, v036ColumnCount, "V036 columns must not leak into the Phase 29 gate schema");
        });
    }

    @Test
    void v035AddsNullableExecutionColumnsOnQcExceptions() throws Exception {
        runWithV035Schema("velan_p298_columns", ds -> {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            List<Map<String, Object>> columns = jdbc.queryForList(
                    "SELECT column_name, data_type, is_nullable FROM information_schema.columns "
                            + "WHERE table_schema = current_schema() AND table_name = 'qc_exceptions' "
                            + "AND column_name IN ('executed_at','executed_by','target_snapshot_step_id','extra_step_id')");
            assertEquals(4, columns.size(), "V035 must add exactly the four execution columns");

            Map<String, Map<String, Object>> byName = new java.util.HashMap<>();
            for (Map<String, Object> row : columns) {
                byName.put((String) row.get("column_name"), row);
            }
            assertTrue(byName.containsKey("executed_at"));
            assertTrue(byName.containsKey("executed_by"));
            assertTrue(byName.containsKey("target_snapshot_step_id"));
            assertTrue(byName.containsKey("extra_step_id"));
            for (Map<String, Object> row : columns) {
                assertEquals("YES", row.get("is_nullable"), row.get("column_name") + " must be nullable");
            }
            assertEquals("timestamp with time zone", byName.get("executed_at").get("data_type"));
            assertEquals("uuid", byName.get("executed_by").get("data_type"));
            assertEquals("uuid", byName.get("target_snapshot_step_id").get("data_type"));
            assertEquals("uuid", byName.get("extra_step_id").get("data_type"));

            Integer sourceExceptionColumn = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns "
                            + "WHERE table_schema = current_schema() AND table_name = 'sc_product_template_steps' "
                            + "AND column_name = 'source_exception_id' AND is_nullable = 'YES'",
                    Integer.class);
            assertEquals(1, sourceExceptionColumn, "V035 must add nullable source_exception_id");
        });
    }

    @Test
    void v035ExtendsPieceOperationStatusCheckAndKeepsHistoryStatuses() throws Exception {
        runWithV035Schema("velan_p298_status", ds -> {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            String definition = jdbc.queryForObject(
                    "SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                            + "WHERE conname = 'chk_piece_operations_status' AND conrelid = 'piece_operations'::regclass",
                    String.class);
            assertNotNull(definition, "V035 must recreate chk_piece_operations_status");
            for (String status : List.of(
                    "PENDING", "READY", "OPENED", "QC_PENDING", "QC_IN_PROGRESS", "PASSED", "FAILED",
                    "CONCESSION_ACCEPTED", "BYPASSED", "SUPERSEDED", "RESOLVED_BY_EXTRA", "CANCELLED")) {
                assertTrue(definition.contains("'" + status + "'"),
                        "chk_piece_operations_status must allow " + status + ": " + definition);
            }
            assertTrue(!definition.contains("'INVALID_STATUS'"),
                    "Status check must not contain arbitrary values: " + definition);
        });
    }

    @Test
    void v035AddsPhase29IndexesAndSetNullSourceExceptionForeignKey() throws Exception {
        runWithV035Schema("velan_p298_fk", ds -> {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            String schema = jdbc.queryForObject("SELECT current_schema()", String.class);

            List<String> indexes = jdbc.queryForList(
                    "SELECT indexname FROM pg_indexes WHERE schemaname = ? AND indexname IN (?, ?)",
                    String.class, schema, "idx_qc_exceptions_executed_by", "idx_sc_pts_source_exception_id");
            assertEquals(2, indexes.size(),
                    "V035 must create idx_qc_exceptions_executed_by and idx_sc_pts_source_exception_id");

            String deleteAction = jdbc.queryForObject(
                    "SELECT confdeltype FROM pg_constraint "
                            + "WHERE conname = 'sc_product_template_steps_source_exception_id_fkey' "
                            + "AND conrelid = 'sc_product_template_steps'::regclass",
                    String.class);
            assertEquals("n", deleteAction,
                    "source_exception_id must use ON DELETE SET NULL so purge_sc can delete exceptions first");
        });
    }
}
