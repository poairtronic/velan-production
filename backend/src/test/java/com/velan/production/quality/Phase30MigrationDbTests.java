package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase30MigrationDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void v036FreshSchemaConstraintsCompositeFkLineageDepthAndPurgeSc() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p30_mig_fresh", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            Integer v036Applied = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM flyway_schema_history WHERE version::int = 36 AND success = TRUE",
                    Integer.class);
            assertEquals(1, v036Applied);

            UUID sectionId = insertSection(jdbc);
            UUID userId = insertUser(jdbc);
            UUID opId = insertOperation(jdbc, sectionId, "IN_HOUSE");
            UUID prodId = insertProduct(jdbc);
            UUID otherProdId = insertProduct(jdbc);
            UUID scId = insertScHeader(jdbc, userId, "SC-P30-MIG-1", "ARCHIVED");
            UUID otherScId = insertScHeader(jdbc, userId, "SC-P30-MIG-2", "ACTIVE");
            UUID scProductId = insertScProduct(jdbc, scId, prodId, 10);
            UUID otherScProductId = insertScProduct(jdbc, otherScId, otherProdId, 10);
            UUID stepId = insertSnapshotStep(jdbc, scId, scProductId, 1, "OPERATION", opId);

            UUID origPieceId = UUID.randomUUID();
            UUID replPieceId = UUID.randomUUID();
            UUID otherScPieceId = UUID.randomUUID();
            UUID pieceOpId = UUID.randomUUID();
            UUID excId = UUID.randomUUID();
            UUID lineageId = UUID.randomUUID();

            // chk_pieces_status accepts REJECTED and AWAITING_REPLACEMENT_RELEASE
            jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement)
                    VALUES (?, ?, ?, 1, 'SC-P30-MIG-1-P001', 'REJECTED', FALSE)
                    """, origPieceId, scId, scProductId);
            jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement)
                    VALUES (?, ?, ?, 2, 'SC-P30-MIG-1-P001-R1', 'AWAITING_REPLACEMENT_RELEASE', TRUE)
                    """, replPieceId, scId, scProductId);
            jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement)
                    VALUES (?, ?, ?, 1, 'SC-P30-MIG-2-P001', 'IN_PRODUCTION', FALSE)
                    """, otherScPieceId, otherScId, otherScProductId);

            // chk_pieces_status rejects invalid status
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement)
                    VALUES (?, ?, ?, 3, 'SC-P30-MIG-1-P003', 'NOT_A_VALID_STATUS', FALSE)
                    """, UUID.randomUUID(), scId, scProductId));

            jdbc.update("""
                    INSERT INTO piece_operations
                      (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version)
                    VALUES (?, ?, ?, ?, 1, 'FAILED', 0)
                    """, pieceOpId, scId, origPieceId, stepId);

            // Composite FK (replacement_piece_id, sc_id) rejects a piece from another SC
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    INSERT INTO qc_exceptions
                      (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version, replacement_piece_id)
                    VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'bad', 'EXECUTED', 'PENDING', ?, 0, ?)
                    """, UUID.randomUUID(), scId, origPieceId, pieceOpId, userId, otherScPieceId));

            // Valid composite FK succeeds
            jdbc.update("""
                    INSERT INTO qc_exceptions
                      (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version, replacement_piece_id)
                    VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'bad', 'EXECUTED', 'PENDING', ?, 0, ?)
                    """, excId, scId, origPieceId, pieceOpId, userId, replPieceId);

            // lineage_depth defaults to 1 when omitted
            jdbc.update("""
                    INSERT INTO piece_replacement_lineage
                      (id, sc_id, qc_exception_id, original_piece_id, replacement_piece_id, created_by)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, lineageId, scId, excId, origPieceId, replPieceId, userId);

            Integer defaultDepth = jdbc.queryForObject(
                    "SELECT lineage_depth FROM piece_replacement_lineage WHERE id = ?",
                    Integer.class,
                    lineageId);
            assertEquals(1, defaultDepth);

            // lineage_depth CHECK (lineage_depth >= 1) rejects 0
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    INSERT INTO piece_replacement_lineage
                      (id, sc_id, qc_exception_id, original_piece_id, replacement_piece_id, created_by, lineage_depth)
                    VALUES (?, ?, ?, ?, ?, ?, 0)
                    """, UUID.randomUUID(), scId, excId, origPieceId, replPieceId, userId));

            // purge_sc(scId) deletes piece_replacement_lineage, qc_exceptions (with replacement_piece_id), and pieces cleanly
            UUID excelFileId = insertFile(jdbc, scId, userId, "purge-excel.xlsx");
            UUID pdfFileId = insertFile(jdbc, scId, userId, "purge-pdf.pdf");
            jdbc.update("""
                    INSERT INTO sc_archive_summary
                      (id, sc_id, sc_number, status, excel_file_id, pdf_file_id, piece_count, operation_count, value_count, approved_by, approved_at)
                    VALUES (?, ?, 'SC-P30-MIG-1', 'PURGE_APPROVED', ?, ?, 2, 1, 0, ?, NOW())
                    """, UUID.randomUUID(), scId, excelFileId, pdfFileId, userId);

            var deletedCounts = jdbc.queryForList("SELECT table_name, deleted_count FROM purge_sc(?)", scId);
            assertTrue(deletedCounts.stream().anyMatch(r -> "piece_replacement_lineage".equals(r.get("table_name"))
                    && ((Number) r.get("deleted_count")).longValue() == 1L));
            assertTrue(deletedCounts.stream().anyMatch(r -> "qc_exceptions".equals(r.get("table_name"))
                    && ((Number) r.get("deleted_count")).longValue() == 1L));
            assertTrue(deletedCounts.stream().anyMatch(r -> "pieces".equals(r.get("table_name"))
                    && ((Number) r.get("deleted_count")).longValue() == 2L));

            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM piece_replacement_lineage WHERE sc_id = ?", Integer.class, scId));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM qc_exceptions WHERE sc_id = ?", Integer.class, scId));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, scId));
        });
    }

    @Test
    void v036AppliesCleanlyOnSchemaHoldingV035EraData() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "p30_mig_v35", (conn, schema) -> {
            Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("35")
                    .validateOnMigrate(false)
                    .load()
                    .migrate();

            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            UUID sectionId = insertSection(jdbc);
            UUID userId = insertUser(jdbc);
            UUID opId = insertOperation(jdbc, sectionId, "IN_HOUSE");
            UUID prodId = insertProduct(jdbc);
            UUID scId = insertScHeader(jdbc, userId, "SC-P30-V35", "ACTIVE");
            UUID scProductId = insertScProduct(jdbc, scId, prodId, 10);
            UUID stepId = insertSnapshotStep(jdbc, scId, scProductId, 1, "OPERATION", opId);

            UUID origPieceId = UUID.randomUUID();
            UUID replPieceId = UUID.randomUUID();
            UUID pieceOpId = UUID.randomUUID();
            UUID excId = UUID.randomUUID();
            UUID lineageId = UUID.randomUUID();

            jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement)
                    VALUES (?, ?, ?, 1, 'SC-P30-V35-P001', 'ON_HOLD_QC_FAILED', FALSE)
                    """, origPieceId, scId, scProductId);
            jdbc.update("""
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement)
                    VALUES (?, ?, ?, 2, 'SC-P30-V35-P001-R1', 'AWAITING_MATERIAL', TRUE)
                    """, replPieceId, scId, scProductId);
            jdbc.update("""
                    INSERT INTO piece_operations
                      (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version)
                    VALUES (?, ?, ?, ?, 1, 'FAILED', 0)
                    """, pieceOpId, scId, origPieceId, stepId);
            jdbc.update("""
                    INSERT INTO qc_exceptions
                      (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version)
                    VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'v35 existing', 'OPEN', 'PENDING', ?, 0)
                    """, excId, scId, origPieceId, pieceOpId, userId);
            jdbc.update("""
                    INSERT INTO piece_replacement_lineage
                      (id, sc_id, qc_exception_id, original_piece_id, replacement_piece_id, created_by)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, lineageId, scId, excId, origPieceId, replPieceId, userId);

            // Apply V036 on top of V035-era data
            Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .target("36")
                    .validateOnMigrate(false)
                    .load()
                    .migrate();

            Integer depth = jdbc.queryForObject(
                    "SELECT lineage_depth FROM piece_replacement_lineage WHERE id = ?",
                    Integer.class,
                    lineageId);
            assertEquals(1, depth);

            UUID replColumn = jdbc.queryForObject(
                    "SELECT replacement_piece_id FROM qc_exceptions WHERE id = ?",
                    UUID.class,
                    excId);
            assertNull(replColumn);
            assertNotNull(jdbc.queryForObject(
                    "SELECT version FROM flyway_schema_history WHERE version::int = 36 AND success = TRUE",
                    String.class));
        });
    }

    private static UUID insertSection(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Sec')",
                id, "S-" + id.toString().substring(0, 6));
        return id;
    }

    private static UUID insertUser(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', ?, 'h', ?, ?)",
                id, "pm." + id.toString().substring(0, 8), "EMP-" + id.toString().substring(0, 6), DEPT_ID);
        return id;
    }

    private static UUID insertOperation(JdbcTemplate jdbc, UUID sectionId, String kind) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op', ?, ?)",
                id, "OP-" + id.toString().substring(0, 6), sectionId, kind);
        return id;
    }

    private static UUID insertProduct(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)",
                id, "Prod-" + id.toString().substring(0, 6));
        return id;
    }

    private static UUID insertScHeader(JdbcTemplate jdbc, UUID userId, String scNumber, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', ?, ?)",
                id, scNumber, status, userId);
        return id;
    }

    private static UUID insertScProduct(JdbcTemplate jdbc, UUID scId, UUID productId, int qty) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                id, scId, productId, qty);
        return id;
    }

    private static UUID insertSnapshotStep(
            JdbcTemplate jdbc, UUID scId, UUID scProductId, int stepOrder, String nodeType, UUID opId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sc_product_template_steps
                  (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id)
                VALUES (?, ?, ?, ?, ?, ?, FALSE, NULL)
                """, id, scId, scProductId, stepOrder, nodeType, opId);
        return id;
    }

    private static UUID insertFile(JdbcTemplate jdbc, UUID scId, UUID userId, String fileName) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by)
                VALUES (?, ?, ?, ?, 'application/octet-stream', 10, ?, ?)
                """, id, scId, "test/" + id + "/" + fileName, fileName, "0".repeat(64), userId);
        return id;
    }
}
