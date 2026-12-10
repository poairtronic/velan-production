package com.velan.production.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase31MigrationDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void v037AppliesOnV036WithExistingRowsAndClearsLegacyEcrStatus() throws Exception {
        withV036SeededAndMigratedToV037((jdbc, schema) -> {
            Integer nonNullLegacy = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM qc_exceptions WHERE ecr_status IS NOT NULL", Integer.class);
            assertEquals(0, nonNullLegacy, "V037 must clear all pre-Phase-31 ecr_status rows to NULL");
        });
    }

    @Test
    void v037RenamesEcrReferenceAndCreatesOutboxUniqueIndex() throws Exception {
        withV036SeededAndMigratedToV037((jdbc, schema) -> {
            Integer renamedExists = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ? AND table_name = 'qc_exceptions' AND column_name = 'ecr_report_number'",
                    Integer.class, schema);
            assertEquals(1, renamedExists);

            Integer oldRefExists = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ? AND table_name = 'qc_exceptions' AND column_name = 'ecr_reference'",
                    Integer.class, schema);
            assertEquals(0, oldRefExists);

            Integer uniqueIdxExists = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = ? AND indexname = 'uq_outbox_events_ecr_exception_raised'",
                    Integer.class, schema);
            assertEquals(1, uniqueIdxExists);
        });
    }

    @Test
    void v037EnforcesNewEcrStatusCheckConstraintAndLeavesOutboxEventIdNull() throws Exception {
        withV036SeededAndMigratedToV037((jdbc, schema) -> {
            UUID anyExcId = jdbc.queryForObject("SELECT id FROM qc_exceptions LIMIT 1", UUID.class);
            jdbc.update("UPDATE qc_exceptions SET ecr_status = 'RESOLVED_MANUALLY' WHERE id = ?", anyExcId);
            assertEquals("RESOLVED_MANUALLY", jdbc.queryForObject(
                    "SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, anyExcId));

            assertThrows(DataIntegrityViolationException.class, () ->
                    jdbc.update("UPDATE qc_exceptions SET ecr_status = 'FAILED' WHERE id = ?", anyExcId));

            assertNull(jdbc.queryForObject(
                    "SELECT ecr_outbox_event_id FROM qc_exceptions WHERE id = ?", UUID.class, anyExcId));
            assertTrue(true);
        });
    }

    @FunctionalInterface
    private interface MigratedAssertion {
        void verify(JdbcTemplate jdbc, String schema);
    }

    private void withV036SeededAndMigratedToV037(MigratedAssertion assertion) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "p31_mig_v36", (conn, schema) -> {
            Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("36")
                    .load()
                    .migrate();

            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
            }
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(conn, true));

            UUID sectionId = UUID.randomUUID();
            jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, ?)", sectionId, "S-P31", "Sec P31");
            UUID userId = UUID.randomUUID();
            jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'U1', ?, 'h', ?, ?)",
                    userId, "u." + userId.toString().substring(0, 8), "EMP-" + userId.toString().substring(0, 6), DEPT_ID);
            UUID opId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op1', ?, 'IN_HOUSE')",
                    opId, "OP-" + opId.toString().substring(0, 6), sectionId);
            UUID prodId = UUID.randomUUID();
            jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)",
                    prodId, "Prod-" + prodId.toString().substring(0, 6));
            UUID scId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-P31-M', 'MANUAL', 'ACTIVE', ?)",
                    scId, userId);
            UUID scProdId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 5)", scProdId, scId, prodId);
            UUID stepId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE, NULL)",
                    stepId, scId, scProdId, opId);

            // Seed 3 qc_exceptions rows with old V009 ecr_status values: PENDING, SENT, FAILED
            int serialNo = 1;
            for (String legacyStatus : new String[]{"PENDING", "SENT", "FAILED"}) {
                UUID pieceId = UUID.randomUUID();
                jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED', FALSE)",
                        pieceId, scId, scProdId, serialNo++, "SN-" + legacyStatus);
                UUID poId = UUID.randomUUID();
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'FAILED', 0)",
                        poId, scId, pieceId, stepId);
                jdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, ecr_reference, raised_by, version) VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'r', 'OPEN', ?, 'OLD-REF', ?, 1)",
                        UUID.randomUUID(), scId, pieceId, poId, legacyStatus, userId);
            }

            // Now apply V037
            Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("37")
                    .load()
                    .migrate();

            assertion.verify(jdbc, schema);
        });
    }
}
