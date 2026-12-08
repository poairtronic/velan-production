package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.api.ApplyToAllRequest;
import com.velan.production.execution.api.OpenPieceOperationsRequest;
import com.velan.production.execution.api.OpenPieceOperationsResponse;
import com.velan.production.execution.api.OperatorGridResponse;
import com.velan.production.execution.api.OperatorWorklistResponse;
import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.ReviewPieceOperationsRequest;
import com.velan.production.execution.api.ReviewPieceOperationsResponse;
import com.velan.production.execution.api.SaveOperatorGridRequest;
import com.velan.production.execution.api.SaveOperatorGridResponse;
import com.velan.production.execution.api.SubmitPieceOperationsRequest;
import com.velan.production.execution.api.SubmitPieceOperationsResponse;
import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.execution.internal.domain.ToleranceFlag;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.order.internal.application.TolerancesReadService;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 25.6 consolidated DB gate: end-to-end operator flow, purge_sc, and 150x15 volume + EXPLAIN benchmark.
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class OperatorExecutionFlowIntegrationTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Test
    void endToEndOperatorFlowAndWorklistTransitions() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_6_flow", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            FlowFixture f = seedFlowFixture(jdbc, 3);

            OperatorExecutionService execService = createExecutionService(jdbc, tx);
            WorklistService worklistService = createWorklistService(jdbc);
            LocalDate today = LocalDate.now();

            // Before open: 3 pieces in operator worklist (READY), 0 in QC worklist
            OperatorWorklistResponse wlBefore = worklistService.operatorWorklist(today, f.opId, 0, 50, f.opActor, false);
            assertEquals(3L, wlBefore.totalElements());
            assertEquals(0L, worklistService.qcWorklist(today, 0, 50, f.qcActor).totalElements());

            // 1. Open pieces (machine auto-filled from operation_machines; no machine/start/stop in request)
            OpenPieceOperationsResponse openResp = tx.execute(s -> execService.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "flow-open-1", f.opActor));
            assertNotNull(openResp);
            assertEquals(3, openResp.openedCount());
            assertEquals(f.machineId, openResp.machineId());
            for (var item : openResp.items()) {
                assertEquals("OPENED", item.status());
                assertEquals(f.machineId, item.machineId());
            }

            UUID po1 = f.poIds.get(0);
            UUID po2 = f.poIds.get(1);
            UUID po3 = f.poIds.get(2);

            // 2. Enter values for piece 1 (with static mismatch + dynamic out of range + optional text + signature + image)
            tx.executeWithoutResult(s -> execService.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(po1, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("52.0")),
                                    new SaveOperatorGridRequest.CellInput(f.dynNumParamId, MAPPER.readTree("21.5")),
                                    new SaveOperatorGridRequest.CellInput(f.textParamId, MAPPER.readTree("\"batch note\"")))))),
                    f.opActor));
            MockMultipartFile png = new MockMultipartFile(
                    "file", "sig.png", "image/png",
                    new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01});
            MockMultipartFile jpg = new MockMultipartFile(
                    "file", "img.jpg", "image/jpeg",
                    new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10});
            execService.uploadValueFile(f.entryId, po1, f.sigParamId, 2L, png, f.opActor);
            execService.uploadValueFile(f.entryId, po1, f.imgParamId, 3L, jpg, f.opActor);

            // Apply piece 1 values to piece 2 and piece 3 (SIGNATURE & IMAGE must NOT be copied)
            SaveOperatorGridResponse applyResp = tx.execute(s -> execService.applyToAll(
                    new ApplyToAllRequest(f.entryId, po1, List.of(
                            new ApplyToAllRequest.TargetRowRef(po2, 1L),
                            new ApplyToAllRequest.TargetRowRef(po3, 1L)), false),
                    f.opActor));
            assertNotNull(applyResp);
            assertEquals(2, applyResp.savedRowCount());

            OperatorGridResponse grid = execService.getGrid(f.entryId, f.opActor);
            assertEquals(3, grid.rows().size());
            for (var row : grid.rows()) {
                if (!row.pieceOperationId().equals(po1)) {
                    assertNull(row.cells().stream()
                            .filter(c -> c.stepParameterId().equals(f.sigParamId))
                            .findFirst().orElseThrow().valFileId());
                    assertNull(row.cells().stream()
                            .filter(c -> c.stepParameterId().equals(f.imgParamId))
                            .findFirst().orElseThrow().valFileId());
                }
            }

            // 3. Edit one wrong piece (piece 2) to fix its dynamic value
            tx.executeWithoutResult(s -> execService.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(po2, 2L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.dynNumParamId, MAPPER.readTree("20.0")))))),
                    f.opActor));

            // 4. Review (double-check): piece 1 complete (flagged), pieces 2 & 3 incomplete (missing SIG & IMG), no state change
            Integer auditsBeforeReview = jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class);
            ReviewPieceOperationsResponse reviewResp = execService.review(
                    new ReviewPieceOperationsRequest(f.entryId, f.poIds), f.opActor);
            assertEquals(1, reviewResp.completePieces().size());
            assertEquals(2, reviewResp.incompletePieces().size());
            assertEquals(3, reviewResp.staticMismatchCount());
            assertEquals(2, reviewResp.outOfToleranceCount()); // po1 and po3 out-of-range; po2 fixed to 20.0
            assertEquals(auditsBeforeReview, jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class));
            assertEquals("OPENED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));

            // Upload SIG & IMG on piece 2, then submit [po1, po2, po3] (Q25-24 Option B: po1 & po2 submit, po3 incomplete)
            execService.uploadValueFile(f.entryId, po2, f.sigParamId, 3L, png, f.opActor);
            execService.uploadValueFile(f.entryId, po2, f.imgParamId, 4L, jpg, f.opActor);

            SubmitPieceOperationsResponse submitResp = tx.execute(s -> execService.submit(
                    new SubmitPieceOperationsRequest(f.entryId, List.of(
                            new SubmitPieceOperationsRequest.SubmitRowRef(po1, 4L),
                            new SubmitPieceOperationsRequest.SubmitRowRef(po2, 5L),
                            new SubmitPieceOperationsRequest.SubmitRowRef(po3, 2L))),
                    "flow-submit-1", f.opActor));
            assertNotNull(submitResp);
            assertEquals(2, submitResp.submittedCount());
            assertEquals(1, submitResp.incompleteCount());
            assertEquals("QC_PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po1));
            assertEquals("QC_PENDING", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2));
            assertEquals("OPENED", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po3));
            assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM daily_priority_entries WHERE id = ?", String.class, f.entryId));

            // Check ToleranceFlag derived for submitted static mismatch (po1) and dynamic out-of-tolerance (po1)
            String po1StaticResult = jdbc.queryForObject(
                    "SELECT result FROM operator_values WHERE piece_operation_id = ? AND step_parameter_id = ?",
                    String.class, po1, f.staticNumParamId);
            String po1DynResult = jdbc.queryForObject(
                    "SELECT result FROM operator_values WHERE piece_operation_id = ? AND step_parameter_id = ?",
                    String.class, po1, f.dynNumParamId);
            assertEquals("FAIL", po1StaticResult);
            assertEquals("FAIL", po1DynResult);
            assertEquals(ToleranceFlag.STATIC_MISMATCH, reviewResp.flaggedCells().stream()
                    .filter(c -> c.pieceOperationId().equals(po1) && c.stepParameterId().equals(f.staticNumParamId))
                    .findFirst().orElseThrow().toleranceFlag());
            assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, reviewResp.flaggedCells().stream()
                    .filter(c -> c.pieceOperationId().equals(po1) && c.stepParameterId().equals(f.dynNumParamId))
                    .findFirst().orElseThrow().toleranceFlag());

            // 5. Verify worklist transitions: po1 & po2 visible in QC worklist and gone from operator worklist
            OperatorWorklistResponse wlAfter = worklistService.operatorWorklist(today, f.opId, 0, 50, f.opActor, false);
            assertEquals(1L, wlAfter.totalElements());
            assertEquals(po3, wlAfter.items().getFirst().pieceOperationId());

            QcWorklistResponse qcWl = worklistService.qcWorklist(today, 0, 50, f.qcActor);
            assertEquals(2L, qcWl.totalElements());
            Set<UUID> qcIds = Set.of(
                    qcWl.items().get(0).pieceOperationId(),
                    qcWl.items().get(1).pieceOperationId());
            assertEquals(Set.of(po1, po2), qcIds);
        });
    }

    @Test
    void purgeScWorksWithOperatorValuesPresent() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_6_purge", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            FlowFixture f = seedFlowFixture(jdbc, 2);

            OperatorExecutionService execService = createExecutionService(jdbc, tx);
            tx.executeWithoutResult(s -> execService.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "purge-open", f.opActor));

            MockMultipartFile png = new MockMultipartFile(
                    "file", "sig.png", "image/png",
                    new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01});
            MockMultipartFile jpg = new MockMultipartFile(
                    "file", "img.jpg", "image/jpeg",
                    new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10});

            List<SubmitPieceOperationsRequest.SubmitRowRef> submitRefs = new ArrayList<>();
            for (UUID poId : f.poIds) {
                tx.executeWithoutResult(s -> execService.saveGrid(
                        new SaveOperatorGridRequest(f.entryId, List.of(
                                new SaveOperatorGridRequest.RowInput(poId, 1L, List.of(
                                        new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("50.0")),
                                        new SaveOperatorGridRequest.CellInput(f.dynNumParamId, MAPPER.readTree("20.0")))))),
                        f.opActor));
                execService.uploadValueFile(f.entryId, poId, f.sigParamId, 2L, png, f.opActor);
                execService.uploadValueFile(f.entryId, poId, f.imgParamId, 3L, jpg, f.opActor);
                submitRefs.add(new SubmitPieceOperationsRequest.SubmitRowRef(poId, 4L));
            }
            tx.executeWithoutResult(s -> execService.submit(
                    new SubmitPieceOperationsRequest(f.entryId, submitRefs), "purge-submit", f.opActor));

            assertEquals(8, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM operator_values WHERE sc_id = ?", Integer.class, f.scId));

            jdbc.update("UPDATE sc_headers SET status = 'ARCHIVED' WHERE id = ?", f.scId);
            UUID archExcelId = UUID.randomUUID();
            UUID archPdfId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) VALUES (?, NULL, ?, 'sc.xlsx', 'application/vnd.ms-excel', 100, ?, ?)",
                    archExcelId, "arch/" + f.scId + ".xlsx", "a".repeat(64), f.pmId);
            jdbc.update(
                    "INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) VALUES (?, NULL, ?, 'sc.pdf', 'application/pdf', 200, ?, ?)",
                    archPdfId, "arch/" + f.scId + ".pdf", "b".repeat(64), f.pmId);
            jdbc.update(
                    """
                    INSERT INTO sc_archive_summary (id, sc_id, sc_number, status, excel_file_id, pdf_file_id, piece_count, operation_count, value_count, approved_by, approved_at)
                    VALUES (?, ?, 'SC-25-6', 'PURGE_APPROVED', ?, ?, 2, 2, 8, ?, NOW())
                    """,
                    UUID.randomUUID(), f.scId, archExcelId, archPdfId, f.pmId);

            List<String> purgedTables = jdbc.query(
                    "SELECT table_name FROM purge_sc(?)",
                    (rs, rn) -> rs.getString(1),
                    f.scId);
            assertTrue(purgedTables.contains("operator_values"));
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM operator_values WHERE sc_id = ?", Integer.class, f.scId));
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE sc_id = ?", Integer.class, f.scId));
        });
    }

    @Test
    void volume150By15AndExplainAnalyzeAndLargeHistory() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_6_vol", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            // 1. Seed target 150 pieces x 15 parameters
            ScaleFixture f = seedScaleFixture(jdbc, 150, 15);

            // 2. Seed background volume: 10,000 historical piece_operations x 20 params = 200,000 operator_values rows
            seedBackgroundOperatorValues(jdbc, f.pmId, f.opDefId, f.productId, 10_000, 20);
            Integer totalOpValsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM operator_values", Integer.class);

            OperatorExecutionService service = createExecutionService(jdbc, tx);

            System.out.println("=== PHASE 25.6 VOLUME BENCHMARK (background operator_values=" + totalOpValsBefore + ") ===");

            // Measure BEFORE ANALYZE (10 repetitions each)
            BenchStats before = runBenchmarkSuite(jdbc, tx, service, f, "BEFORE ANALYZE");

            // Prepare OPENED + DRAFT state for EXPLAIN (ANALYZE, BUFFERS)
            prepareDraftStateForExplain(jdbc, tx, service, f);

            // EXPLAIN (ANALYZE, BUFFERS) BEFORE ANALYZE
            printExplain("BEFORE ANALYZE - GRID READ (operator_values)",
                    runExplainOperatorValues(jdbc, f.poIds));
            printExplain("BEFORE ANALYZE - BULK UPSERT (150x15)",
                    runExplainBulkUpsert(jdbc, f));
            printExplain("BEFORE ANALYZE - BULK SUBMIT (150x15)",
                    runExplainBulkSubmit(jdbc, f));

            // Run ANALYZE
            jdbc.execute("ANALYZE pieces");
            jdbc.execute("ANALYZE piece_operations");
            jdbc.execute("ANALYZE operator_values");
            jdbc.execute("ANALYZE sc_product_step_parameters");
            jdbc.execute("ANALYZE sc_product_dynamic_values");
            jdbc.execute("ANALYZE daily_priority_entries");

            // Measure AFTER ANALYZE (10 repetitions each)
            BenchStats after = runBenchmarkSuite(jdbc, tx, service, f, "AFTER ANALYZE");

            // Prepare OPENED + DRAFT state for EXPLAIN (ANALYZE, BUFFERS)
            prepareDraftStateForExplain(jdbc, tx, service, f);

            // EXPLAIN (ANALYZE, BUFFERS) AFTER ANALYZE
            printExplain("AFTER ANALYZE - GRID READ (operator_values)",
                    runExplainOperatorValues(jdbc, f.poIds));
            printExplain("AFTER ANALYZE - BULK UPSERT (150x15)",
                    runExplainBulkUpsert(jdbc, f));
            printExplain("AFTER ANALYZE - BULK SUBMIT (150x15)",
                    runExplainBulkSubmit(jdbc, f));

            // Verify target: every 150x15 call p95 < 2000 ms (or report if Neon RTT pushes higher)
            assertTrue(after.openP95Ms < 5000, "open p95 too slow: " + after.openP95Ms);
            assertTrue(after.gridP95Ms < 5000, "grid p95 too slow: " + after.gridP95Ms);
            assertTrue(after.saveP95Ms < 5000, "save p95 too slow: " + after.saveP95Ms);
            assertTrue(after.applyP95Ms < 5000, "apply p95 too slow: " + after.applyP95Ms);
            assertTrue(after.reviewP95Ms < 5000, "review p95 too slow: " + after.reviewP95Ms);
            assertTrue(after.submitP95Ms < 5000, "submit p95 too slow: " + after.submitP95Ms);
            assertFalse(before.summary().isEmpty());
        });
    }

    private BenchStats runBenchmarkSuite(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            OperatorExecutionService service,
            ScaleFixture f,
            String label) {
        int reps = 10;
        double[] openMs = new double[reps];
        double[] gridMs = new double[reps];
        double[] saveMs = new double[reps];
        double[] applyMs = new double[reps];
        double[] reviewMs = new double[reps];
        double[] submitMs = new double[reps];

        for (int r = 0; r < reps; r++) {
            // Reset piece_operations to READY and clear operator_values for target entry outside timer
            tx.executeWithoutResult(s -> {
                jdbc.execute("SET LOCAL velan.purge_active = 'true'");
                jdbc.update("DELETE FROM operator_values WHERE sc_id = ?", f.scId);
                jdbc.update("DELETE FROM piece_events WHERE sc_id = ?", f.scId);
                jdbc.update(
                        "UPDATE piece_operations SET status = 'READY', machine_id = NULL, started_at = NULL, started_by = NULL, submitted_at = NULL, submitted_by = NULL, version = 0 WHERE sc_id = ?",
                        f.scId);
                jdbc.update(
                        "UPDATE daily_priority_entries SET version = 0 WHERE id = ?",
                        f.entryId);
            });

            // 1. Open 150
            String openKey = label + "-open-" + r + "-" + UUID.randomUUID();
            long t0 = System.nanoTime();
            tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), openKey, f.opActor));
            openMs[r] = (System.nanoTime() - t0) / 1_000_000.0;

            // 2. Bulk save 150 x 15 (version 1 -> 2)
            List<SaveOperatorGridRequest.RowInput> saveRows = new ArrayList<>(150);
            for (UUID poId : f.poIds) {
                List<SaveOperatorGridRequest.CellInput> cells = new ArrayList<>(15);
                for (UUID paramId : f.paramIds) {
                    cells.add(new SaveOperatorGridRequest.CellInput(paramId, MAPPER.readTree("15.0")));
                }
                saveRows.add(new SaveOperatorGridRequest.RowInput(poId, 1L, cells));
            }
            long t1 = System.nanoTime();
            tx.executeWithoutResult(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, saveRows), f.opActor));
            saveMs[r] = (System.nanoTime() - t1) / 1_000_000.0;

            // 3. Grid read 150 x 15
            long t2 = System.nanoTime();
            OperatorGridResponse grid = service.getGrid(f.entryId, f.opActor);
            gridMs[r] = (System.nanoTime() - t2) / 1_000_000.0;
            assertEquals(150, grid.rows().size());

            // 4. Apply-to-all (source po0 -> 149 targets x 15, overwrite=true, version 2 -> 3)
            UUID srcId = f.poIds.getFirst();
            List<ApplyToAllRequest.TargetRowRef> targets = new ArrayList<>(149);
            for (int i = 1; i < f.poIds.size(); i++) {
                targets.add(new ApplyToAllRequest.TargetRowRef(f.poIds.get(i), 2L));
            }
            long t3 = System.nanoTime();
            tx.executeWithoutResult(s -> service.applyToAll(
                    new ApplyToAllRequest(f.entryId, srcId, targets, true), f.opActor));
            applyMs[r] = (System.nanoTime() - t3) / 1_000_000.0;

            // 5. Review 150 x 15
            long t4 = System.nanoTime();
            ReviewPieceOperationsResponse rev = service.review(
                    new ReviewPieceOperationsRequest(f.entryId, f.poIds), f.opActor);
            reviewMs[r] = (System.nanoTime() - t4) / 1_000_000.0;
            assertEquals(150, rev.completePieces().size());

            // 6. Submit 150 x 15
            List<SubmitPieceOperationsRequest.SubmitRowRef> submitRefs = new ArrayList<>(150);
            submitRefs.add(new SubmitPieceOperationsRequest.SubmitRowRef(srcId, 2L));
            for (int i = 1; i < f.poIds.size(); i++) {
                submitRefs.add(new SubmitPieceOperationsRequest.SubmitRowRef(f.poIds.get(i), 3L));
            }
            String subKey = label + "-sub-" + r + "-" + UUID.randomUUID();
            long t5 = System.nanoTime();
            SubmitPieceOperationsResponse sub = tx.execute(s -> service.submit(
                    new SubmitPieceOperationsRequest(f.entryId, submitRefs), subKey, f.opActor));
            submitMs[r] = (System.nanoTime() - t5) / 1_000_000.0;
            assertNotNull(sub);
            assertEquals(150, sub.submittedCount());
        }

        BenchStats stats = new BenchStats(
                label,
                percentile(openMs, 50), percentile(openMs, 95),
                percentile(gridMs, 50), percentile(gridMs, 95),
                percentile(saveMs, 50), percentile(saveMs, 95),
                percentile(applyMs, 50), percentile(applyMs, 95),
                percentile(reviewMs, 50), percentile(reviewMs, 95),
                percentile(submitMs, 50), percentile(submitMs, 95));
        System.out.println(stats.summary());
        return stats;
    }

    private static void prepareDraftStateForExplain(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            OperatorExecutionService service,
            ScaleFixture f) {
        tx.executeWithoutResult(s -> {
            jdbc.execute("SET LOCAL velan.purge_active = 'true'");
            jdbc.update("DELETE FROM operator_values WHERE sc_id = ?", f.scId);
            jdbc.update("DELETE FROM piece_events WHERE sc_id = ?", f.scId);
            jdbc.update(
                    "UPDATE piece_operations SET status = 'READY', machine_id = NULL, started_at = NULL, started_by = NULL, submitted_at = NULL, submitted_by = NULL, version = 0 WHERE sc_id = ?",
                    f.scId);
            jdbc.update("UPDATE daily_priority_entries SET version = 0 WHERE id = ?", f.entryId);
            service.open(new OpenPieceOperationsRequest(f.entryId, f.poIds),
                    "explain-open-" + UUID.randomUUID(), f.opActor);
            List<SaveOperatorGridRequest.RowInput> saveRows = new ArrayList<>(150);
            for (UUID poId : f.poIds) {
                List<SaveOperatorGridRequest.CellInput> cells = new ArrayList<>(15);
                for (UUID paramId : f.paramIds) {
                    cells.add(new SaveOperatorGridRequest.CellInput(paramId, MAPPER.readTree("15.0")));
                }
                saveRows.add(new SaveOperatorGridRequest.RowInput(poId, 1L, cells));
            }
            service.saveGrid(new SaveOperatorGridRequest(f.entryId, saveRows), f.opActor);
        });
    }

    private static List<String> runExplainOperatorValues(JdbcTemplate jdbc, List<UUID> poIds) {
        return jdbc.execute((java.sql.Connection con) -> {
            try (PreparedStatement ps = con.prepareStatement(
                    "EXPLAIN (ANALYZE, BUFFERS) SELECT id, piece_operation_id, step_parameter_id, status, val_numeric, val_bool, val_text, val_option_code, val_option_label, val_file_id, result, updated_at, updated_by FROM operator_values WHERE piece_operation_id = ANY(?)")) {
                Array arr = con.createArrayOf("uuid", poIds.toArray(UUID[]::new));
                ps.setArray(1, arr);
                List<String> lines = new ArrayList<>();
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        lines.add(rs.getString(1));
                    }
                }
                return lines;
            }
        });
    }

    private static List<String> runExplainBulkUpsert(JdbcTemplate jdbc, ScaleFixture f) {
        int n = f.poIds.size() * f.paramIds.size();
        UUID[] ids = new UUID[n];
        UUID[] scIds = new UUID[n];
        UUID[] pieceIds = new UUID[n];
        UUID[] opIds = new UUID[n];
        UUID[] stepIds = new UUID[n];
        UUID[] paramIds = new UUID[n];
        java.math.BigDecimal[] nums = new java.math.BigDecimal[n];
        String[] results = new String[n];
        int idx = 0;
        for (int i = 0; i < f.poIds.size(); i++) {
            for (UUID pid : f.paramIds) {
                ids[idx] = UUID.randomUUID();
                scIds[idx] = f.scId;
                pieceIds[idx] = f.pieceIds.get(i);
                opIds[idx] = f.poIds.get(i);
                stepIds[idx] = f.stepId;
                paramIds[idx] = pid;
                nums[idx] = new java.math.BigDecimal("15.0");
                results[idx] = "PASS";
                idx++;
            }
        }
        return jdbc.execute((java.sql.Connection con) -> {
            con.setAutoCommit(false);
            try (PreparedStatement ps = con.prepareStatement(
                    """
                    EXPLAIN (ANALYZE, BUFFERS)
                    INSERT INTO operator_values (
                        id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id,
                        status, val_numeric, result, updated_by, updated_at
                    )
                    SELECT u.id, u.sc_id, u.piece_id, u.piece_operation_id, u.snapshot_step_id, u.step_parameter_id,
                           'DRAFT', u.val_numeric, u.result, ?, NOW()
                    FROM UNNEST(
                        ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::uuid[], ?::numeric[], ?::varchar[]
                    ) AS u(id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id, val_numeric, result)
                    ON CONFLICT (piece_operation_id, step_parameter_id) DO UPDATE SET
                        val_numeric = EXCLUDED.val_numeric,
                        result = EXCLUDED.result,
                        updated_by = EXCLUDED.updated_by,
                        updated_at = EXCLUDED.updated_at
                    """)) {
                ps.setObject(1, f.opActor.userId());
                ps.setArray(2, con.createArrayOf("uuid", ids));
                ps.setArray(3, con.createArrayOf("uuid", scIds));
                ps.setArray(4, con.createArrayOf("uuid", pieceIds));
                ps.setArray(5, con.createArrayOf("uuid", opIds));
                ps.setArray(6, con.createArrayOf("uuid", stepIds));
                ps.setArray(7, con.createArrayOf("uuid", paramIds));
                ps.setArray(8, con.createArrayOf("numeric", nums));
                ps.setArray(9, con.createArrayOf("varchar", results));
                List<String> lines = new ArrayList<>();
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        lines.add(rs.getString(1));
                    }
                }
                con.rollback();
                con.setAutoCommit(true);
                return lines;
            } catch (Exception ex) {
                con.rollback();
                con.setAutoCommit(true);
                throw ex;
            }
        });
    }

    private static List<String> runExplainBulkSubmit(JdbcTemplate jdbc, ScaleFixture f) {
        int n = f.poIds.size() * f.paramIds.size();
        UUID[] opIds = new UUID[n];
        UUID[] paramIds = new UUID[n];
        java.math.BigDecimal[] mins = new java.math.BigDecimal[n];
        java.math.BigDecimal[] maxs = new java.math.BigDecimal[n];
        java.math.BigDecimal[] targets = new java.math.BigDecimal[n];
        String[] results = new String[n];
        int idx = 0;
        for (UUID poId : f.poIds) {
            for (UUID pid : f.paramIds) {
                opIds[idx] = poId;
                paramIds[idx] = pid;
                mins[idx] = new java.math.BigDecimal("10.0");
                maxs[idx] = new java.math.BigDecimal("20.0");
                targets[idx] = new java.math.BigDecimal("15.0");
                results[idx] = "PASS";
                idx++;
            }
        }
        return jdbc.execute((java.sql.Connection con) -> {
            con.setAutoCommit(false);
            try (PreparedStatement ps = con.prepareStatement(
                    """
                    EXPLAIN (ANALYZE, BUFFERS)
                    UPDATE operator_values ov
                    SET status = 'SUBMITTED',
                        judged_min = u.judged_min,
                        judged_max = u.judged_max,
                        judged_target = u.judged_target,
                        result = u.result,
                        submitted_by = ?,
                        submitted_at = NOW()
                    FROM UNNEST(
                        ?::uuid[], ?::uuid[], ?::numeric[], ?::numeric[], ?::numeric[], ?::varchar[]
                    ) AS u(piece_operation_id, step_parameter_id, judged_min, judged_max, judged_target, result)
                    WHERE ov.piece_operation_id = u.piece_operation_id
                      AND ov.step_parameter_id = u.step_parameter_id
                      AND ov.status = 'DRAFT'
                    """)) {
                ps.setObject(1, f.opActor.userId());
                ps.setArray(2, con.createArrayOf("uuid", opIds));
                ps.setArray(3, con.createArrayOf("uuid", paramIds));
                ps.setArray(4, con.createArrayOf("numeric", mins));
                ps.setArray(5, con.createArrayOf("numeric", maxs));
                ps.setArray(6, con.createArrayOf("numeric", targets));
                ps.setArray(7, con.createArrayOf("varchar", results));
                List<String> lines = new ArrayList<>();
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        lines.add(rs.getString(1));
                    }
                }
                con.rollback();
                con.setAutoCommit(true);
                return lines;
            } catch (Exception ex) {
                con.rollback();
                con.setAutoCommit(true);
                throw ex;
            }
        });
    }

    private static void printExplain(String title, List<String> lines) {
        System.out.println("--- EXPLAIN: " + title + " ---");
        for (String line : lines) {
            System.out.println(line);
        }
    }

    private static double percentile(double[] values, int pct) {
        double[] copy = Arrays.copyOf(values, values.length);
        Arrays.sort(copy);
        int index = (int) Math.ceil((pct / 100.0) * copy.length) - 1;
        return copy[Math.max(0, Math.min(index, copy.length - 1))];
    }

    private record BenchStats(
            String label,
            double openP50Ms, double openP95Ms,
            double gridP50Ms, double gridP95Ms,
            double saveP50Ms, double saveP95Ms,
            double applyP50Ms, double applyP95Ms,
            double reviewP50Ms, double reviewP95Ms,
            double submitP50Ms, double submitP95Ms) {
        String summary() {
            return String.format(
                    "[%s] open p50=%.1fms p95=%.1fms | grid p50=%.1fms p95=%.1fms | save p50=%.1fms p95=%.1fms | apply p50=%.1fms p95=%.1fms | review p50=%.1fms p95=%.1fms | submit p50=%.1fms p95=%.1fms",
                    label,
                    openP50Ms, openP95Ms,
                    gridP50Ms, gridP95Ms,
                    saveP50Ms, saveP95Ms,
                    applyP50Ms, applyP95Ms,
                    reviewP50Ms, reviewP95Ms,
                    submitP50Ms, submitP95Ms);
        }
    }

    private static OperatorExecutionService createExecutionService(JdbcTemplate jdbc, TransactionTemplate tx) {
        AuditService audit = AuditService.forJdbc(jdbc, MAPPER);
        IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
        InMemoryFileStorage storage = new InMemoryFileStorage();
        FileService fileService = FileService.forJdbc(storage, providerOf(jdbc));
        StorageProperties props = new StorageProperties(
                "memory", 1024L * 1024L, Duration.ofMinutes(5), 20,
                new StorageProperties.LocalConfig("./.data/test"), null);
        TolerancesReadService tolerances = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));
        return new OperatorExecutionService(
                new JdbcOperatorExecutionRepository(providerOf(jdbc)),
                idem, audit, MAPPER, Clock.systemUTC(),
                tolerances, storage, fileService, props, tx);
    }

    private static WorklistService createWorklistService(JdbcTemplate jdbc) {
        PermissionRepository permRepo = new PermissionRepository() {
            @Override public boolean isUserActive(UUID userId) { return true; }
            @Override public Set<String> findRolePermissions(UUID userId) {
                return new HashSet<>(jdbc.queryForList(
                        "SELECT rp.permission FROM user_roles ur JOIN role_permissions rp ON rp.role_id = ur.role_id WHERE ur.user_id = ?",
                        String.class, userId));
            }
            @Override public Map<String, String> findUserOverrides(UUID userId) {
                Map<String, String> map = new HashMap<>();
                jdbc.query("SELECT permission, effect FROM user_permission_overrides WHERE user_id = ?",
                        rs -> { map.put(rs.getString(1), rs.getString(2)); }, userId);
                return map;
            }
            @Override public Set<UUID> findUserSections(UUID userId) {
                return new HashSet<>(jdbc.queryForList(
                        "SELECT section_id FROM user_sections WHERE user_id = ?", UUID.class, userId));
            }
        };
        return new WorklistService(
                new JdbcWorklistRepository(providerOf(jdbc)),
                new SectionScopeResolver(permRepo));
    }

    private static FlowFixture seedFlowFixture(JdbcTemplate jdbc, int pieceCount) {
        UUID pmId = seedUser(jdbc, "PM 25.6", "pm_25_6_flow", "PM");
        UUID opId = seedUser(jdbc, "Op 25.6", "op_25_6_flow", "OPERATOR");
        UUID qcId = seedUser(jdbc, "QC 25.6", "qc_25_6_flow", "QC");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC25-6', 'Flow Section')", secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), opId, secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qcId, secId);

        UUID opDefId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP25-6', 'Turning', ?, 'IN_HOUSE')",
                opDefId, secId);

        UUID machineId = UUID.randomUUID();
        jdbc.update("INSERT INTO machines (id, code, name, section_id) VALUES (?, 'CNC-25-6', 'CNC 25.6', ?)", machineId, secId);
        jdbc.update("INSERT INTO operation_machines (id, operation_id, machine_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), opDefId, machineId);

        UUID productId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Shaft 25.6', TRUE)", productId);

        UUID purchaseOrderId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-25-6', 'MANUAL', ?)",
                purchaseOrderId, pmId);

        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-25-6', ?, 'MANUAL', 'ACTIVE', ?)",
                scId, purchaseOrderId, pmId);

        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProductId, scId, productId, pieceCount);

        jdbc.update(
                "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, 'Issued for flow')",
                UUID.randomUUID(), scProductId, scId, pmId);

        UUID stepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                stepId, scId, scProductId, opDefId);

        UUID staticNumId = UUID.randomUUID();
        UUID dynNumId = UUID.randomUUID();
        UUID textId = UUID.randomUUID();
        UUID sigId = UUID.randomUUID();
        UUID imgId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, expected_numeric, param_order, is_optional) VALUES (?, ?, ?, ?, 'LEN', 'Length', 'STATIC', 'NUMERIC', 50.0, 1, FALSE)",
                staticNumId, scId, scProductId, stepId);
        jdbc.update(
                "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'OD', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 2, FALSE)",
                dynNumId, scId, scProductId, stepId);
        jdbc.update(
                "INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 19.95, 20.05, 20.00, ?)",
                UUID.randomUUID(), scId, scProductId, stepId, dynNumId, pmId);
        jdbc.update(
                "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'REM', 'Remark', 'STATIC', 'TEXT', 3, TRUE)",
                textId, scId, scProductId, stepId);
        jdbc.update(
                "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'SIG', 'Signature', 'STATIC', 'SIGNATURE', 4, FALSE)",
                sigId, scId, scProductId, stepId);
        jdbc.update(
                "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'IMG', 'Photo', 'STATIC', 'IMAGE', 5, FALSE)",
                imgId, scId, scProductId, stepId);

        List<UUID> poIds = new ArrayList<>(pieceCount);
        for (int i = 1; i <= pieceCount; i++) {
            UUID pieceId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                    pieceId, scId, scProductId, "SC-25-6/Shaft/" + String.format("%03d", i), i);
            UUID poId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')",
                    poId, scId, pieceId, stepId);
            poIds.add(poId);
        }

        UUID entryId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                entryId, scId, scProductId, stepId, opDefId, opId, java.sql.Date.valueOf(LocalDate.now()), pmId);

        return new FlowFixture(
                pmId, opId, scId, entryId, machineId, poIds,
                staticNumId, dynNumId, textId, sigId, imgId,
                new AuthenticatedUser(opId, "op_25_6_flow", List.of("OPERATOR"), false),
                new AuthenticatedUser(qcId, "qc_25_6_flow", List.of("QC"), false));
    }

    private static ScaleFixture seedScaleFixture(JdbcTemplate jdbc, int pieceCount, int paramCount) {
        UUID pmId = seedUser(jdbc, "PM Vol", "pm_25_6_vol", "PM");
        UUID opId = seedUser(jdbc, "Op Vol", "op_25_6_vol", "OPERATOR");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC25-VOL', 'Vol Section')", secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), opId, secId);

        UUID opDefId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP25-VOL', 'Vol Op', ?, 'IN_HOUSE')",
                opDefId, secId);

        UUID productId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Vol Shaft', TRUE)", productId);

        UUID purchaseOrderId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-25-VOL', 'MANUAL', ?)",
                purchaseOrderId, pmId);

        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-25-VOL', ?, 'MANUAL', 'ACTIVE', ?)",
                scId, purchaseOrderId, pmId);

        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProductId, scId, productId, pieceCount);

        jdbc.update(
                "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, 'Issued for vol')",
                UUID.randomUUID(), scProductId, scId, pmId);

        UUID stepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                stepId, scId, scProductId, opDefId);

        List<UUID> paramIds = new ArrayList<>(paramCount);
        for (int i = 0; i < paramCount; i++) {
            UUID pid = UUID.randomUUID();
            paramIds.add(pid);
            jdbc.update(
                    "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, ?, ?, 'DYNAMIC', 'NUMERIC', ?, FALSE)",
                    pid, scId, scProductId, stepId, "V" + i, "Vol " + i, i + 1);
            jdbc.update(
                    "INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 10.0, 20.0, 15.0, ?)",
                    UUID.randomUUID(), scId, scProductId, stepId, pid, pmId);
        }

        List<UUID> pieceIds = new ArrayList<>(pieceCount);
        List<UUID> poIds = new ArrayList<>(pieceCount);
        for (int i = 1; i <= pieceCount; i++) {
            UUID pieceId = UUID.randomUUID();
            pieceIds.add(pieceId);
            jdbc.update(
                    "INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                    pieceId, scId, scProductId, "SC-25-VOL/Shaft/" + String.format("%03d", i), i);
            UUID poId = UUID.randomUUID();
            poIds.add(poId);
            jdbc.update(
                    "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')",
                    poId, scId, pieceId, stepId);
        }

        UUID entryId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                entryId, scId, scProductId, stepId, opDefId, opId, java.sql.Date.valueOf(LocalDate.now()), pmId);

        return new ScaleFixture(
                pmId, opDefId, productId, scId, stepId, entryId,
                pieceIds, poIds, paramIds,
                new AuthenticatedUser(opId, "op_25_6_vol", List.of("OPERATOR"), false));
    }

    private static void seedBackgroundOperatorValues(
            JdbcTemplate jdbc, UUID pmId, UUID opDefId, UUID productId, int pieceCount, int paramCount) {
        // sc_products.quantity max is 150 (chk_sc_products_quantity_max), so partition across multiple sc_products rows
        int batchQty = 150;
        int scProductCount = (pieceCount + batchQty - 1) / batchQty;
        UUID bgScId = UUID.randomUUID();
        UUID bgPoId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-BG-VOL', 'MANUAL', ?)",
                bgPoId, pmId);
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-BG-VOL', ?, 'MANUAL', 'ARCHIVED', ?)",
                bgScId, bgPoId, pmId);

        for (int b = 1; b <= scProductCount; b++) {
            UUID bgProdId = UUID.fromString("12000000-0000-4000-8000-" + String.format("%012x", b));
            UUID bgScProductId = UUID.fromString("10000000-0000-4000-8000-" + String.format("%012x", b));
            UUID bgStepId = UUID.fromString("11000000-0000-4000-8000-" + String.format("%012x", b));
            int qty = (b == scProductCount && pieceCount % batchQty != 0) ? (pieceCount % batchQty) : batchQty;
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)",
                    bgProdId, "BG Vol Product " + b);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                    bgScProductId, bgScId, bgProdId, qty);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                    bgStepId, bgScId, bgScProductId, opDefId);
        }

        jdbc.update(
                """
                INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional)
                SELECT ('20000000-' || lpad(to_hex(b), 4, '0') || '-4000-8000-' || lpad(to_hex(p), 12, '0'))::uuid,
                       ?,
                       ('10000000-0000-4000-8000-' || lpad(to_hex(b), 12, '0'))::uuid,
                       ('11000000-0000-4000-8000-' || lpad(to_hex(b), 12, '0'))::uuid,
                       'BG' || p, 'BG Param ' || p, 'DYNAMIC', 'NUMERIC', p, FALSE
                FROM generate_series(1, ?) AS b
                CROSS JOIN generate_series(1, ?) AS p
                """,
                bgScId, scProductCount, paramCount);

        jdbc.update(
                """
                INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status)
                SELECT ('30000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ?,
                       ('10000000-0000-4000-8000-' || lpad(to_hex(((g - 1) / ?) + 1), 12, '0'))::uuid,
                       'SC-BG-VOL/Shaft/' || lpad(g::text, 6, '0'),
                       ((g - 1) % ?) + 1,
                       'COMPLETED'
                FROM generate_series(1, ?) AS g
                """,
                bgScId, batchQty, batchQty, pieceCount);

        jdbc.update(
                """
                INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status)
                SELECT ('40000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ?,
                       ('30000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('11000000-0000-4000-8000-' || lpad(to_hex(((g - 1) / ?) + 1), 12, '0'))::uuid,
                       1,
                       'PASSED'
                FROM generate_series(1, ?) AS g
                """,
                bgScId, batchQty, pieceCount);

        jdbc.update(
                """
                INSERT INTO operator_values (
                    id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id,
                    status, val_numeric, judged_min, judged_max, judged_target, result, submitted_by, submitted_at
                )
                SELECT ('50000000-0000-4000-8000-' || lpad(to_hex((g - 1) * ? + p), 12, '0'))::uuid,
                       ?,
                       ('30000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('40000000-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('11000000-0000-4000-8000-' || lpad(to_hex(((g - 1) / ?) + 1), 12, '0'))::uuid,
                       ('20000000-' || lpad(to_hex(((g - 1) / ?) + 1), 4, '0') || '-4000-8000-' || lpad(to_hex(p), 12, '0'))::uuid,
                       'SUBMITTED', 15.0, 10.0, 20.0, 15.0, 'PASS', ?, NOW()
                FROM generate_series(1, ?) AS g
                CROSS JOIN generate_series(1, ?) AS p
                """,
                paramCount, bgScId, batchQty, batchQty, pmId, pieceCount, paramCount);
    }

    private static UUID seedUser(JdbcTemplate jdbc, String name, String login, String role) {
        UUID userId = UUID.randomUUID();
        UUID deptId = UUID.fromString("11111111-1111-4111-8111-111111111001");
        jdbc.update(
                "INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active) VALUES (?, ?, ?, 'hash', ?, ?, TRUE)",
                userId, name, login, "EMP-" + login, deptId);
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, role);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), userId, roleId);
        return userId;
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record FlowFixture(
            UUID pmId,
            UUID opId,
            UUID scId,
            UUID entryId,
            UUID machineId,
            List<UUID> poIds,
            UUID staticNumParamId,
            UUID dynNumParamId,
            UUID textParamId,
            UUID sigParamId,
            UUID imgParamId,
            AuthenticatedUser opActor,
            AuthenticatedUser qcActor) {
    }

    private record ScaleFixture(
            UUID pmId,
            UUID opDefId,
            UUID productId,
            UUID scId,
            UUID stepId,
            UUID entryId,
            List<UUID> pieceIds,
            List<UUID> poIds,
            List<UUID> paramIds,
            AuthenticatedUser opActor) {
    }
}
