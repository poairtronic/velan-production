package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.api.ApplyToAllRequest;
import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.api.OpenPieceOperationsRequest;
import com.velan.production.execution.api.OperatorWorklistResponse;
import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.QcWorklistSummaryResponse;
import com.velan.production.execution.api.ReviewPieceOperationsRequest;
import com.velan.production.execution.api.SaveOperatorGridRequest;
import com.velan.production.execution.api.SubmitPieceOperationsRequest;
import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.execution.internal.application.WorklistService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.execution.internal.infrastructure.JdbcWorklistRepository;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.quality.api.ApplyToAllQcRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsResponse;
import com.velan.production.quality.api.QcGridResponse;
import com.velan.production.quality.api.ReviewQcPieceOperationsRequest;
import com.velan.production.quality.api.ReviewQcPieceOperationsResponse;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SaveQcGridResponse;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsResponse;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.DisabledFileStorage;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import com.velan.production.shared.tolerance.ToleranceFlag;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 26.6 consolidated DB gate: end-to-end Operator -> QC flow, all Section D.3
 * requirement scenarios, V033 constraint/purge verification, and 150x15 volume + EXPLAIN benchmark.
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class QcExecutionFlowIntegrationTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void endToEndOperatorAndQcFlowPassedFailedVendorCompletedAndDone() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_6_e2e", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            E2eFixture f = seedE2eFixture(jdbc, 3, "IN_HOUSE");

            OperatorExecutionService opService = createOperatorService(jdbc, tx);
            QcExecutionService qcService = createQcService(jdbc, tx, f.tolerancesPort);
            WorklistService worklistService = createWorklistService(jdbc);
            LocalDate today = LocalDate.now();

            // 1. Operator opens 3 pieces, enters values on piece 1, applies to all, edits piece 3, reviews & submits
            tx.executeWithoutResult(s -> opService.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poStep1Ids), "e2e-op-open", f.opActor));

            UUID po1 = f.poStep1Ids.get(0);
            UUID po2 = f.poStep1Ids.get(1);
            UUID po3 = f.poStep1Ids.get(2);

            tx.executeWithoutResult(s -> opService.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(po1, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                                    new SaveOperatorGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(20.0)),
                                    new SaveOperatorGridRequest.CellInput(f.textId, MAPPER.valueToTree("op note")))))),
                    f.opActor));
            tx.executeWithoutResult(s -> opService.applyToAll(
                    new ApplyToAllRequest(f.entryId, po1, List.of(
                            new ApplyToAllRequest.TargetRowRef(po2, 1L),
                            new ApplyToAllRequest.TargetRowRef(po3, 1L)), false),
                    f.opActor));
            tx.executeWithoutResult(s -> opService.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(po3, 2L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(25.0)))))),
                    f.opActor));

            var opReview = opService.review(
                    new ReviewPieceOperationsRequest(f.entryId, f.poStep1Ids), f.opActor);
            assertEquals(3, opReview.completePieces().size());
            assertEquals(1, opReview.outOfToleranceCount());

            var opSubmit = tx.execute(s -> opService.submit(
                    new SubmitPieceOperationsRequest(f.entryId, List.of(
                            new SubmitPieceOperationsRequest.SubmitRowRef(po1, 2L),
                            new SubmitPieceOperationsRequest.SubmitRowRef(po2, 2L),
                            new SubmitPieceOperationsRequest.SubmitRowRef(po3, 3L))),
                    "e2e-op-sub", f.opActor));
            assertNotNull(opSubmit);
            assertEquals(3, opSubmit.submittedCount());

            // 2. QC worklist & summary show 3 pending; operator worklist is empty
            OperatorWorklistResponse opWlAfter = worklistService.operatorWorklist(today, f.opActor.userId(), 0, 50, f.opActor, false);
            assertEquals(0L, opWlAfter.totalElements());
            QcWorklistResponse qcWl = worklistService.qcWorklist(null, f.scId, f.scProductId, f.step1Id, null, 0, 50, f.qcActor);
            assertEquals(3L, qcWl.totalElements());
            QcWorklistSummaryResponse qcSum = worklistService.qcSummary(null, f.qcActor);
            assertEquals(3L, qcSum.items().getFirst().qcPendingCount());

            // 3. QC opens, reads grid (sees operator values read-only), applies to all, edits piece 3, saves draft, reviews, submits
            tx.executeWithoutResult(s -> qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, f.poStep1Ids),
                    "e2e-qc-open", f.qcActor));

            QcGridResponse qcGrid = qcService.getGrid(f.scProductId, f.step1Id, f.qcActor);
            assertEquals(3, qcGrid.rows().size());
            assertNotNull(qcGrid.rows().get(0).cells().get(0).operatorValue());
            assertEquals(0, new BigDecimal("50.0").compareTo(qcGrid.rows().get(0).cells().get(0).operatorValue().valNumeric()));

            tx.executeWithoutResult(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(po1, 4L, List.of(
                                    new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                                    new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(20.0)))))),
                    f.qcActor));
            tx.executeWithoutResult(s -> qcService.applyToAll(
                    new ApplyToAllQcRequest(f.scProductId, f.step1Id, po1, List.of(
                            new ApplyToAllQcRequest.TargetRowRef(po2, 4L),
                            new ApplyToAllQcRequest.TargetRowRef(po3, 5L)), false),
                    f.qcActor));
            // Edit piece 3 to fail dynamic tolerance
            tx.executeWithoutResult(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(po3, 6L, List.of(
                                    new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(25.0)))))),
                    f.qcActor));

            ReviewQcPieceOperationsResponse qcReview = qcService.review(
                    new ReviewQcPieceOperationsRequest(f.scProductId, f.step1Id, f.poStep1Ids), f.qcActor);
            assertEquals(3, qcReview.completePieces().size());
            assertEquals("PASSED", qcReview.completePieces().get(0).predictedOutcome());
            assertEquals("PASSED", qcReview.completePieces().get(1).predictedOutcome());
            assertEquals("FAILED", qcReview.completePieces().get(2).predictedOutcome());

            // Submit piece 1 & 2 (PASS) and piece 3 (FAIL)
            SubmitQcPieceOperationsResponse qcSub1 = tx.execute(s -> qcService.submit(
                    new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(po1, 5L),
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(po2, 5L),
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(po3, 7L))),
                    "e2e-qc-sub-1", f.qcActor));
            assertNotNull(qcSub1);
            assertEquals(3, qcSub1.submittedCount());
            assertEquals("READY", jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, f.poStep2Ids.get(0)));
            assertEquals("READY", jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, f.poStep2Ids.get(1)));
            assertEquals("PENDING", jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, f.poStep2Ids.get(2)));
            assertEquals("ON_HOLD_QC_FAILED", jdbc.queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, f.pieceIds.get(2)));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM qc_exceptions", Integer.class));
            // Entry stays ACTIVE because piece 3 failed
            assertEquals("ACTIVE", jdbc.queryForObject(
                    "SELECT status FROM daily_priority_entries WHERE id = ?", String.class, f.entryId));

            // 4. Single-step last-operation piece completes -> COMPLETED & entry becomes DONE when all passed
            E2eFixture singleStep = seedE2eFixture(jdbc, 1, null);
            QcExecutionService qcSingle = createQcService(jdbc, tx, singleStep.tolerancesPort);
            UUID singlePo = singleStep.poStep1Ids.getFirst();
            jdbc.update("UPDATE piece_operations SET status = 'QC_PENDING' WHERE id = ?", singlePo);
            tx.executeWithoutResult(s -> qcSingle.open(
                    new OpenQcPieceOperationsRequest(singleStep.scProductId, singleStep.step1Id, List.of(singlePo)),
                    "e2e-last-open", singleStep.qcActor));
            tx.executeWithoutResult(s -> qcSingle.saveGrid(
                    new SaveQcGridRequest(singleStep.scProductId, singleStep.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(singlePo, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(singleStep.staticNumId, MAPPER.valueToTree(50.0)),
                                    new SaveQcGridRequest.CellInput(singleStep.dynNumId, MAPPER.valueToTree(20.0)))))),
                    singleStep.qcActor));
            tx.executeWithoutResult(s -> qcSingle.submit(
                    new SubmitQcPieceOperationsRequest(singleStep.scProductId, singleStep.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(singlePo, 2L))),
                    "e2e-last-sub", singleStep.qcActor));
            assertEquals("COMPLETED", jdbc.queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, singleStep.pieceIds.getFirst()));
            assertEquals("DONE", jdbc.queryForObject(
                    "SELECT status FROM daily_priority_entries WHERE id = ?", String.class, singleStep.entryId));
        });
    }

    @Test
    void target10Operator15FlaggedQc10GivesPassed() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_6_op15_qc10", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            E2eFixture f = seedE2eFixture(jdbc, 1, "IN_HOUSE", new BigDecimal("9.95"), new BigDecimal("10.00"), new BigDecimal("10.05"));
            OperatorExecutionService opService = createOperatorService(jdbc, tx);
            QcExecutionService qcService = createQcService(jdbc, tx, f.tolerancesPort);

            UUID po = f.poStep1Ids.getFirst();
            tx.executeWithoutResult(s -> opService.open(new OpenPieceOperationsRequest(f.entryId, List.of(po)), "op-o", f.opActor));
            tx.executeWithoutResult(s -> opService.saveGrid(new SaveOperatorGridRequest(f.entryId, List.of(
                    new SaveOperatorGridRequest.RowInput(po, 1L, List.of(
                            new SaveOperatorGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                            new SaveOperatorGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(15.0)))))), f.opActor));
            tx.executeWithoutResult(s -> opService.submit(new SubmitPieceOperationsRequest(f.entryId, List.of(
                    new SubmitPieceOperationsRequest.SubmitRowRef(po, 2L))), "op-s", f.opActor));

            tx.executeWithoutResult(s -> qcService.open(new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(po)), "qc-o", f.qcActor));
            tx.executeWithoutResult(s -> qcService.saveGrid(new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                    new SaveQcGridRequest.RowInput(po, 4L, List.of(
                            new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                            new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(10.0)))))), f.qcActor));
            var sub = tx.execute(s -> qcService.submit(new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                    new SubmitQcPieceOperationsRequest.SubmitRowRef(po, 5L))), "qc-s", f.qcActor));
            assertNotNull(sub);
            assertEquals("PASSED", sub.submittedPieces().getFirst().status());
        });
    }

    @Test
    void operator10Qc15GivesFailed() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_6_op10_qc15", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            E2eFixture f = seedE2eFixture(jdbc, 1, "IN_HOUSE", new BigDecimal("9.95"), new BigDecimal("10.00"), new BigDecimal("10.05"));
            OperatorExecutionService opService = createOperatorService(jdbc, tx);
            QcExecutionService qcService = createQcService(jdbc, tx, f.tolerancesPort);

            UUID po = f.poStep1Ids.getFirst();
            tx.executeWithoutResult(s -> opService.open(new OpenPieceOperationsRequest(f.entryId, List.of(po)), "op-o", f.opActor));
            tx.executeWithoutResult(s -> opService.saveGrid(new SaveOperatorGridRequest(f.entryId, List.of(
                    new SaveOperatorGridRequest.RowInput(po, 1L, List.of(
                            new SaveOperatorGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                            new SaveOperatorGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(10.0)))))), f.opActor));
            tx.executeWithoutResult(s -> opService.submit(new SubmitPieceOperationsRequest(f.entryId, List.of(
                    new SubmitPieceOperationsRequest.SubmitRowRef(po, 2L))), "op-s", f.opActor));

            tx.executeWithoutResult(s -> qcService.open(new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(po)), "qc-o", f.qcActor));
            tx.executeWithoutResult(s -> qcService.saveGrid(new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                    new SaveQcGridRequest.RowInput(po, 4L, List.of(
                            new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                            new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(15.0)))))), f.qcActor));
            var sub = tx.execute(s -> qcService.submit(new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                    new SubmitQcPieceOperationsRequest.SubmitRowRef(po, 5L))), "qc-s", f.qcActor));
            assertNotNull(sub);
            assertEquals("FAILED", sub.submittedPieces().getFirst().status());
            assertEquals("ON_HOLD_QC_FAILED", sub.submittedPieces().getFirst().pieceStatus());
        });
    }

    @Test
    void qcStaticMismatchAndDynamicOutOfToleranceFlags() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_6_flags", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            E2eFixture f = seedE2eFixture(jdbc, 2, "IN_HOUSE");
            QcExecutionService qcService = createQcService(jdbc, tx, f.tolerancesPort);

            UUID poStaticFail = f.poStep1Ids.get(0);
            UUID poDynFail = f.poStep1Ids.get(1);
            jdbc.update("UPDATE piece_operations SET status = 'QC_PENDING' WHERE id IN (?, ?)", poStaticFail, poDynFail);

            tx.executeWithoutResult(s -> qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(poStaticFail, poDynFail)),
                    "flags-open", f.qcActor));

            SaveQcGridResponse saved = tx.execute(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(poStaticFail, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(99.0)),
                                    new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(20.0)))),
                            new SaveQcGridRequest.RowInput(poDynFail, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                                    new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(25.0)))))),
                    f.qcActor));
            assertNotNull(saved);
            assertEquals(ToleranceFlag.STATIC_MISMATCH, saved.rows().get(0).cells().get(0).toleranceFlag());
            assertEquals(ToleranceFlag.OUT_OF_TOLERANCE, saved.rows().get(1).cells().get(1).toleranceFlag());

            var sub = tx.execute(s -> qcService.submit(
                    new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(poStaticFail, 2L),
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(poDynFail, 2L))),
                    "flags-sub", f.qcActor));
            assertNotNull(sub);
            assertEquals("PASSED", sub.submittedPieces().get(0).status());
            assertEquals("FAILED", sub.submittedPieces().get(1).status());
        });
    }

    @Test
    void wrongDataTypeInvalidOptionAndStaleVersionRejectedOnSaveAndSubmit() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_6_validation", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            E2eFixture f = seedE2eFixture(jdbc, 1, "IN_HOUSE");
            QcExecutionService qcService = createQcService(jdbc, tx, f.tolerancesPort);

            UUID po = f.poStep1Ids.getFirst();
            jdbc.update("UPDATE piece_operations SET status = 'QC_PENDING' WHERE id = ?", po);
            tx.executeWithoutResult(s -> qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(po)), "val-open", f.qcActor));

            assertThrows(ValidationException.class, () -> tx.executeWithoutResult(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(po, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree("not-a-number")))))),
                    f.qcActor)));

            UUID selectId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, expected_option_code, options_json, param_order, is_optional) VALUES (?, ?, ?, ?, 'GRD', 'Grade', 'STATIC', 'SINGLE_SELECT', 'OK', '[{\"code\":\"OK\",\"label\":\"OK\"}]'::jsonb, 4, FALSE)",
                    selectId, f.scId, f.scProductId, f.step1Id);

            assertThrows(ValidationException.class, () -> tx.executeWithoutResult(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(po, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(selectId, MAPPER.valueToTree("BAD_OPT")))))),
                    f.qcActor)));
            jdbc.update("DELETE FROM sc_product_step_parameters WHERE id = ?", selectId);

            assertThrows(ConflictException.class, () -> tx.executeWithoutResult(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(po, 99L, List.of(
                                    new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)))))),
                    f.qcActor)));

            tx.executeWithoutResult(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(po, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                                    new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(20.0)))))),
                    f.qcActor));

            assertThrows(ConflictException.class, () -> tx.executeWithoutResult(s -> qcService.submit(
                    new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(po, 1L))),
                    "val-stale-sub", f.qcActor)));
            assertEquals("QC_IN_PROGRESS", jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, po));
        });
    }

    @Test
    void batchSubmitIncompleteRequiredAndOptionalTextRules() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_6_batch", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            E2eFixture f = seedE2eFixture(jdbc, 2, null);
            QcExecutionService qcService = createQcService(jdbc, tx, f.tolerancesPort);

            UUID poComplete = f.poStep1Ids.get(0);
            UUID poIncomplete = f.poStep1Ids.get(1);
            jdbc.update("UPDATE piece_operations SET status = 'QC_PENDING' WHERE id IN (?, ?)", poComplete, poIncomplete);

            tx.executeWithoutResult(s -> qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(poComplete, poIncomplete)),
                    "batch-open", f.qcActor));

            tx.executeWithoutResult(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(poComplete, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                                    new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(20.0)),
                                    new SaveQcGridRequest.CellInput(f.textId, MAPPER.valueToTree("   ")))),
                            new SaveQcGridRequest.RowInput(poIncomplete, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)))))),
                    f.qcActor));

            var sub = tx.execute(s -> qcService.submit(
                    new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(poComplete, 2L),
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(poIncomplete, 2L))),
                    "batch-sub", f.qcActor));
            assertNotNull(sub);
            assertEquals(1, sub.submittedCount());
            assertEquals(1, sub.incompleteCount());
            assertEquals("PASSED", jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, poComplete));
            assertEquals("QC_IN_PROGRESS", jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, poIncomplete));
            // Blank optional TEXT draft deleted, no empty SUBMITTED row stored
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM measurement_values WHERE piece_operation_id = ? AND step_parameter_id = ?",
                    Integer.class, poComplete, f.textId));
        });
    }

    @Test
    void qcOpenBeforeOperatorSubmit422SectionScopeIdempotencyReplayAndTriggerImmutability() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_6_guards", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            E2eFixture f = seedE2eFixture(jdbc, 1, null);
            QcExecutionService qcService = createQcService(jdbc, tx, f.tolerancesPort);

            UUID po = f.poStep1Ids.getFirst();
            // 1. QC open before operator submits (READY -> 422 BusinessRuleException)
            assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(s -> qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(po)),
                    "premature-open", f.qcActor)));

            // 2. Section scope enforced (0 sections & wrong section)
            assertThrows(AccessDeniedException.class, () -> tx.executeWithoutResult(s -> qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(po)),
                    "nosec-open", f.qcNoSecActor)));

            // 3. Idempotency replay on open and submit
            jdbc.update("UPDATE piece_operations SET status = 'QC_PENDING' WHERE id = ?", po);
            OpenQcPieceOperationsResponse open1 = tx.execute(s -> qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(po)),
                    "idem-open", f.qcActor));
            OpenQcPieceOperationsResponse open2 = tx.execute(s -> qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(po)),
                    "idem-open", f.qcActor));
            assertEquals(open1, open2);

            tx.executeWithoutResult(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(po, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.staticNumId, MAPPER.valueToTree(50.0)),
                                    new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(20.0)))))),
                    f.qcActor));

            SubmitQcPieceOperationsResponse sub1 = tx.execute(s -> qcService.submit(
                    new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(po, 2L))),
                    "idem-sub", f.qcActor));
            SubmitQcPieceOperationsResponse sub2 = tx.execute(s -> qcService.submit(
                    new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(po, 2L))),
                    "idem-sub", f.qcActor));
            assertEquals(sub1, sub2);

            // 4. Post-submit save, apply-to-all, upload rejected + DB trigger blocks direct UPDATE
            assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(s -> qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(po, 3L, List.of(
                                    new SaveQcGridRequest.CellInput(f.dynNumId, MAPPER.valueToTree(20.0)))))),
                    f.qcActor)));
            assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(s -> qcService.applyToAll(
                    new ApplyToAllQcRequest(f.scProductId, f.step1Id, po, List.of(), false), f.qcActor)));
            MockMultipartFile png = new MockMultipartFile("file", "s.png", "image/png",
                    new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01});
            assertThrows(BusinessRuleException.class, () -> qcService.uploadValueFile(
                    f.scProductId, f.step1Id, po, f.staticNumId, 3L, png, f.qcActor));

            assertThrows(DataAccessException.class, () -> jdbc.update(
                    "UPDATE measurement_values SET val_numeric = 99.0 WHERE piece_operation_id = ?", po));

            // 5. purge_sc works with measurement_values and qc_inspections present
            jdbc.update("UPDATE sc_headers SET status = 'ARCHIVED' WHERE id = ?", f.scId);
            UUID archExcelId = UUID.randomUUID();
            UUID archPdfId = UUID.randomUUID();
            jdbc.update("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) VALUES (?, NULL, ?, 'sc.xlsx', 'application/vnd.ms-excel', 100, ?, ?)",
                    archExcelId, "arch/" + f.scId + ".xlsx", "a".repeat(64), f.pmId);
            jdbc.update("INSERT INTO files (id, sc_id, storage_key, file_name, content_type, size_bytes, checksum_sha256, uploaded_by) VALUES (?, NULL, ?, 'sc.pdf', 'application/pdf', 200, ?, ?)",
                    archPdfId, "arch/" + f.scId + ".pdf", "b".repeat(64), f.pmId);
            jdbc.update("INSERT INTO sc_archive_summary (id, sc_id, sc_number, status, excel_file_id, pdf_file_id, piece_count, operation_count, value_count, approved_by, approved_at) VALUES (?, ?, 'SC-PURGE', 'PURGE_APPROVED', ?, ?, 1, 1, 2, ?, NOW())",
                    UUID.randomUUID(), f.scId, archExcelId, archPdfId, f.pmId);
            jdbc.execute("SELECT purge_sc('" + f.scId + "'::uuid)");
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM measurement_values WHERE sc_id = ?", Integer.class, f.scId));
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM qc_inspections WHERE sc_id = ?", Integer.class, f.scId));
        });
    }

    @Test
    void volume150x15BenchmarkAndExplainAnalyze() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_6_vol", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            int piecesPerBatch = 150;
            int paramCount = 15;
            int batchCount = 10; // 10 repetitions for p50/p95

            VolFixture vf = seedVolumeFixture(jdbc, batchCount, piecesPerBatch, paramCount);
            // Seed ~200,000 background operator_values and ~200,000 background measurement_values
            seedBackgroundValues(jdbc, vf.pmId, vf.opDefId, 13_400, paramCount); // 13,400 * 15 = 201,000 rows each

            Integer bgOpCount = jdbc.queryForObject("SELECT COUNT(*) FROM operator_values", Integer.class);
            Integer bgMeasCount = jdbc.queryForObject("SELECT COUNT(*) FROM measurement_values", Integer.class);
            assertTrue(bgOpCount != null && bgOpCount >= 200_000, "Expected >= 200k operator_values, got " + bgOpCount);
            assertTrue(bgMeasCount != null && bgMeasCount >= 200_000, "Expected >= 200k measurement_values, got " + bgMeasCount);

            QcExecutionService qcService = createQcService(jdbc, tx, vf.tolerancesPort);
            OperatorExecutionService opService = createOperatorService(jdbc, tx);

            // Warm-up connection & plan cache
            qcService.getGrid(vf.batches.getFirst().scProductId, vf.batches.getFirst().stepId, vf.qcActor);

            // BEFORE ANALYZE timings (10 repetitions across 10 batches of 150x15)
            long[] openBefore = new long[batchCount];
            long[] gridBefore = new long[batchCount];
            long[] saveBefore = new long[batchCount];
            long[] applyBefore = new long[batchCount];
            long[] reviewBefore = new long[batchCount];
            long[] submitBefore = new long[batchCount];

            for (int b = 0; b < batchCount; b++) {
                int batchIdx = b;
                VolBatch batch = vf.batches.get(b);
                long t0 = System.nanoTime();
                tx.executeWithoutResult(s -> qcService.open(
                        new OpenQcPieceOperationsRequest(batch.scProductId, batch.stepId, batch.poIds),
                        "vol-open-b-" + batchIdx, vf.qcActor));
                openBefore[b] = (System.nanoTime() - t0) / 1_000_000;

                t0 = System.nanoTime();
                qcService.getGrid(batch.scProductId, batch.stepId, vf.qcActor);
                gridBefore[b] = (System.nanoTime() - t0) / 1_000_000;

                List<SaveQcGridRequest.RowInput> saveRows = new ArrayList<>(piecesPerBatch);
                for (UUID poId : batch.poIds) {
                    List<SaveQcGridRequest.CellInput> cells = new ArrayList<>(paramCount);
                    for (UUID pid : batch.paramIds) {
                        cells.add(new SaveQcGridRequest.CellInput(pid, MAPPER.valueToTree(15.0)));
                    }
                    saveRows.add(new SaveQcGridRequest.RowInput(poId, 1L, cells));
                }
                t0 = System.nanoTime();
                tx.executeWithoutResult(s -> qcService.saveGrid(
                        new SaveQcGridRequest(batch.scProductId, batch.stepId, saveRows), vf.qcActor));
                saveBefore[b] = (System.nanoTime() - t0) / 1_000_000;

                List<ApplyToAllQcRequest.TargetRowRef> targets = new ArrayList<>(piecesPerBatch - 1);
                for (int i = 1; i < piecesPerBatch; i++) {
                    targets.add(new ApplyToAllQcRequest.TargetRowRef(batch.poIds.get(i), 2L));
                }
                t0 = System.nanoTime();
                tx.executeWithoutResult(s -> qcService.applyToAll(
                        new ApplyToAllQcRequest(batch.scProductId, batch.stepId, batch.poIds.getFirst(), targets, true),
                        vf.qcActor));
                applyBefore[b] = (System.nanoTime() - t0) / 1_000_000;

                t0 = System.nanoTime();
                qcService.review(
                        new ReviewQcPieceOperationsRequest(batch.scProductId, batch.stepId, batch.poIds), vf.qcActor);
                reviewBefore[b] = (System.nanoTime() - t0) / 1_000_000;

                List<SubmitQcPieceOperationsRequest.SubmitRowRef> submitRefs = new ArrayList<>(piecesPerBatch);
                submitRefs.add(new SubmitQcPieceOperationsRequest.SubmitRowRef(batch.poIds.getFirst(), 2L));
                for (int i = 1; i < piecesPerBatch; i++) {
                    submitRefs.add(new SubmitQcPieceOperationsRequest.SubmitRowRef(batch.poIds.get(i), 3L));
                }
                t0 = System.nanoTime();
                tx.executeWithoutResult(s -> qcService.submit(
                        new SubmitQcPieceOperationsRequest(batch.scProductId, batch.stepId, submitRefs),
                        "vol-sub-b-" + batchIdx, vf.qcActor));
                submitBefore[b] = (System.nanoTime() - t0) / 1_000_000;
            }

            // Phase 25 Operator submit (150x15) once to prove 25.7 fix
            long tOp0 = System.nanoTime();
            List<SubmitPieceOperationsRequest.SubmitRowRef> opRefs = new ArrayList<>(piecesPerBatch);
            for (UUID poId : vf.opBatchPoIds) {
                opRefs.add(new SubmitPieceOperationsRequest.SubmitRowRef(poId, 1L));
            }
            tx.executeWithoutResult(s -> opService.submit(
                    new SubmitPieceOperationsRequest(vf.opEntryId, opRefs), "vol-op-sub", vf.opActor));
            long opSubmitMs = (System.nanoTime() - tOp0) / 1_000_000;

            // Run ANALYZE and measure AFTER ANALYZE on another 10 batches (or read/EXPLAIN)
            jdbc.execute("ANALYZE operator_values");
            jdbc.execute("ANALYZE measurement_values");
            jdbc.execute("ANALYZE piece_operations");
            jdbc.execute("ANALYZE qc_inspections");

            VolFixture vfAfter = seedVolumeFixture(jdbc, batchCount, piecesPerBatch, paramCount);
            long[] openAfter = new long[batchCount];
            long[] gridAfter = new long[batchCount];
            long[] saveAfter = new long[batchCount];
            long[] applyAfter = new long[batchCount];
            long[] reviewAfter = new long[batchCount];
            long[] submitAfter = new long[batchCount];

            for (int b = 0; b < batchCount; b++) {
                int batchIdx = b;
                VolBatch batch = vfAfter.batches.get(b);
                long t0 = System.nanoTime();
                tx.executeWithoutResult(s -> qcService.open(
                        new OpenQcPieceOperationsRequest(batch.scProductId, batch.stepId, batch.poIds),
                        "vol-open-a-" + batchIdx, vfAfter.qcActor));
                openAfter[b] = (System.nanoTime() - t0) / 1_000_000;

                t0 = System.nanoTime();
                qcService.getGrid(batch.scProductId, batch.stepId, vfAfter.qcActor);
                gridAfter[b] = (System.nanoTime() - t0) / 1_000_000;

                List<SaveQcGridRequest.RowInput> saveRows = new ArrayList<>(piecesPerBatch);
                for (UUID poId : batch.poIds) {
                    List<SaveQcGridRequest.CellInput> cells = new ArrayList<>(paramCount);
                    for (UUID pid : batch.paramIds) {
                        cells.add(new SaveQcGridRequest.CellInput(pid, MAPPER.valueToTree(15.0)));
                    }
                    saveRows.add(new SaveQcGridRequest.RowInput(poId, 1L, cells));
                }
                t0 = System.nanoTime();
                tx.executeWithoutResult(s -> qcService.saveGrid(
                        new SaveQcGridRequest(batch.scProductId, batch.stepId, saveRows), vfAfter.qcActor));
                saveAfter[b] = (System.nanoTime() - t0) / 1_000_000;

                List<ApplyToAllQcRequest.TargetRowRef> targets = new ArrayList<>(piecesPerBatch - 1);
                for (int i = 1; i < piecesPerBatch; i++) {
                    targets.add(new ApplyToAllQcRequest.TargetRowRef(batch.poIds.get(i), 2L));
                }
                t0 = System.nanoTime();
                tx.executeWithoutResult(s -> qcService.applyToAll(
                        new ApplyToAllQcRequest(batch.scProductId, batch.stepId, batch.poIds.getFirst(), targets, true),
                        vfAfter.qcActor));
                applyAfter[b] = (System.nanoTime() - t0) / 1_000_000;

                t0 = System.nanoTime();
                qcService.review(
                        new ReviewQcPieceOperationsRequest(batch.scProductId, batch.stepId, batch.poIds), vfAfter.qcActor);
                reviewAfter[b] = (System.nanoTime() - t0) / 1_000_000;

                List<SubmitQcPieceOperationsRequest.SubmitRowRef> submitRefs = new ArrayList<>(piecesPerBatch);
                submitRefs.add(new SubmitQcPieceOperationsRequest.SubmitRowRef(batch.poIds.getFirst(), 2L));
                for (int i = 1; i < piecesPerBatch; i++) {
                    submitRefs.add(new SubmitQcPieceOperationsRequest.SubmitRowRef(batch.poIds.get(i), 3L));
                }
                t0 = System.nanoTime();
                tx.executeWithoutResult(s -> qcService.submit(
                        new SubmitQcPieceOperationsRequest(batch.scProductId, batch.stepId, submitRefs),
                        "vol-sub-a-" + batchIdx, vfAfter.qcActor));
                submitAfter[b] = (System.nanoTime() - t0) / 1_000_000;
            }

            System.out.println("=== PHASE 26.6 VOLUME TIMINGS (150x15, 200k+ bg rows) ===");
            System.out.printf("BEFORE ANALYZE -> Open p50=%dms p95=%dms | Grid p50=%dms p95=%dms | Save p50=%dms p95=%dms | Apply p50=%dms p95=%dms | Review p50=%dms p95=%dms | Submit p50=%dms p95=%dms%n",
                    p50(openBefore), p95(openBefore), p50(gridBefore), p95(gridBefore),
                    p50(saveBefore), p95(saveBefore), p50(applyBefore), p95(applyBefore),
                    p50(reviewBefore), p95(reviewBefore), p50(submitBefore), p95(submitBefore));
            System.out.printf("AFTER ANALYZE  -> Open p50=%dms p95=%dms | Grid p50=%dms p95=%dms | Save p50=%dms p95=%dms | Apply p50=%dms p95=%dms | Review p50=%dms p95=%dms | Submit p50=%dms p95=%dms%n",
                    p50(openAfter), p95(openAfter), p50(gridAfter), p95(gridAfter),
                    p50(saveAfter), p95(saveAfter), p50(applyAfter), p95(applyAfter),
                    p50(reviewAfter), p95(reviewAfter), p50(submitAfter), p95(submitAfter));
            System.out.printf("PHASE 25.7 Operator submit (150x15) = %dms%n", opSubmitMs);

            // EXPLAIN (ANALYZE, BUFFERS) checks
            VolBatch sample = vfAfter.batches.getFirst();
            UUID[] poArr = sample.poIds.toArray(UUID[]::new);
            List<String> gridPlan = jdbc.query(con -> {
                var ps = con.prepareStatement("EXPLAIN (ANALYZE, BUFFERS) SELECT id, piece_operation_id, step_parameter_id, status FROM measurement_values WHERE piece_operation_id = ANY(?)");
                ps.setArray(1, con.createArrayOf("uuid", poArr));
                return ps;
            }, (rs, rn) -> rs.getString(1));
            List<String> submitMeasPlan = jdbc.query(con -> {
                var ps = con.prepareStatement("EXPLAIN (ANALYZE, BUFFERS) SELECT id FROM measurement_values mv WHERE mv.piece_operation_id = ANY(?) AND mv.status = 'DRAFT'");
                ps.setArray(1, con.createArrayOf("uuid", poArr));
                return ps;
            }, (rs, rn) -> rs.getString(1));
            List<String> markOpPlan = jdbc.query(con -> {
                var ps = con.prepareStatement("EXPLAIN (ANALYZE, BUFFERS) SELECT id FROM operator_values ov WHERE ov.piece_operation_id = ANY(?) AND ov.status = 'DRAFT'");
                ps.setArray(1, con.createArrayOf("uuid", poArr));
                return ps;
            }, (rs, rn) -> rs.getString(1));

            System.out.println("EXPLAIN grid measurement_values: " + String.join(" | ", gridPlan));
            System.out.println("EXPLAIN submit measurement_values DRAFT: " + String.join(" | ", submitMeasPlan));
            System.out.println("EXPLAIN 25.7 operator_values DRAFT: " + String.join(" | ", markOpPlan));

            assertFalse(gridPlan.stream().anyMatch(l -> l.contains("Seq Scan on measurement_values")),
                    "Grid read must not Seq Scan measurement_values");
            assertFalse(submitMeasPlan.stream().anyMatch(l -> l.contains("Seq Scan on measurement_values")),
                    "Submit measurement_values must not Seq Scan");
            assertFalse(markOpPlan.stream().anyMatch(l -> l.contains("Seq Scan on operator_values")),
                    "25.7 operator_values must not Seq Scan");
        });
    }

    private static long p50(long[] values) {
        long[] copy = Arrays.copyOf(values, values.length);
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }

    private static long p95(long[] values) {
        long[] copy = Arrays.copyOf(values, values.length);
        Arrays.sort(copy);
        int idx = Math.min(copy.length - 1, (int) Math.ceil(copy.length * 0.95) - 1);
        return copy[idx];
    }

    private E2eFixture seedE2eFixture(JdbcTemplate jdbc, int pieceCount, String step2Kind) {
        return seedE2eFixture(jdbc, pieceCount, step2Kind,
                new BigDecimal("19.95"), new BigDecimal("20.00"), new BigDecimal("20.05"));
    }

    private E2eFixture seedE2eFixture(
            JdbcTemplate jdbc, int pieceCount, String step2Kind,
            BigDecimal dynMin, BigDecimal dynTarget, BigDecimal dynMax) {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        UUID pmId = seedUser(jdbc, "PM-" + tag, "pm_" + tag, "PM");
        UUID opId = seedUser(jdbc, "OP-" + tag, "op_" + tag, "OPERATOR");
        UUID qcId = seedUser(jdbc, "QC-" + tag, "qc_" + tag, "QC");
        UUID qcNoSecId = seedUser(jdbc, "QC0-" + tag, "qc0_" + tag, "QC");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Sec')", secId, "SEC-" + tag);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), opId, secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qcId, secId);

        UUID opDef1Id = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op 1', ?, 'IN_HOUSE')",
                opDef1Id, "OP1-" + tag, secId);

        UUID machineId = UUID.randomUUID();
        jdbc.update("INSERT INTO machines (id, code, name, section_id, active) VALUES (?, ?, 'M1', ?, TRUE)",
                machineId, "M-" + tag, secId);
        jdbc.update("INSERT INTO operation_machines (id, operation_id, machine_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), opDef1Id, machineId);

        UUID prodId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)", prodId, "Prod-" + tag);
        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-" + tag, pmId);
        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProductId, scId, prodId, pieceCount);
        jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, 'Issued for QC test')",
                UUID.randomUUID(), scProductId, scId, pmId);

        UUID step1Id = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                step1Id, scId, scProductId, opDef1Id);

        UUID step2Id = null;
        if (step2Kind != null) {
            UUID opDef2Id = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op 2', ?, ?)",
                    opDef2Id, "OP2-" + tag, secId, step2Kind);
            step2Id = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 20, 'OPERATION', ?)",
                    step2Id, scId, scProductId, opDef2Id);
        }

        UUID staticNumId = UUID.randomUUID();
        UUID dynNumId = UUID.randomUUID();
        UUID textId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, expected_numeric, param_order, is_optional) VALUES (?, ?, ?, ?, 'LEN', 'Length', 'STATIC', 'NUMERIC', 50.0, 1, FALSE)",
                staticNumId, scId, scProductId, step1Id);
        jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'OD', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 2, FALSE)",
                dynNumId, scId, scProductId, step1Id);
        jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                UUID.randomUUID(), scId, scProductId, step1Id, dynNumId, dynMin, dynMax, dynTarget, pmId);
        jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, 'REM', 'Remark', 'STATIC', 'TEXT', 3, TRUE)",
                textId, scId, scProductId, step1Id);

        List<UUID> pieceIds = new ArrayList<>(pieceCount);
        List<UUID> poStep1Ids = new ArrayList<>(pieceCount);
        List<UUID> poStep2Ids = new ArrayList<>(pieceCount);
        for (int i = 1; i <= pieceCount; i++) {
            UUID pieceId = UUID.randomUUID();
            pieceIds.add(pieceId);
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                    pieceId, scId, scProductId, "SC-" + tag + "/P/" + i, i);
            UUID po1 = UUID.randomUUID();
            poStep1Ids.add(po1);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')",
                    po1, scId, pieceId, step1Id);
            if (step2Id != null) {
                UUID po2 = UUID.randomUUID();
                poStep2Ids.add(po2);
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PENDING')",
                        po2, scId, pieceId, step2Id);
            }
        }

        UUID entryId = UUID.randomUUID();
        jdbc.update("INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                entryId, scId, scProductId, step1Id, opDef1Id, opId, java.sql.Date.valueOf(LocalDate.now()), pmId);

        StepTolerancesReadPort tolerancesPort = id -> List.of(
                new ToleranceParameterResponse(staticNumId, "LEN", "Length", "NUMERIC", "mm", "STATIC", 1,
                        null, new BigDecimal("50.0000"), null, null, null, null, null, null, null, false, false),
                new ToleranceParameterResponse(dynNumId, "OD", "Outer Dia", "NUMERIC", "mm", "DYNAMIC", 2,
                        null, null, null, null, null, null, dynMin, dynTarget, dynMax, false, false),
                new ToleranceParameterResponse(textId, "REM", "Remark", "TEXT", null, "STATIC", 3,
                        null, null, null, null, null, null, null, null, null, false, true));

        return new E2eFixture(pmId, scId, scProductId, step1Id, opDef1Id, entryId,
                staticNumId, dynNumId, textId, null,
                pieceIds, poStep1Ids, poStep2Ids, tolerancesPort,
                new AuthenticatedUser(opId, "op_" + tag, List.of("OPERATOR"), false),
                new AuthenticatedUser(qcId, "qc_" + tag, List.of("QC"), false),
                new AuthenticatedUser(qcNoSecId, "qc0_" + tag, List.of("QC"), false));
    }

    private VolFixture seedVolumeFixture(JdbcTemplate jdbc, int batchCount, int pieceCount, int paramCount) {
        String tag = UUID.randomUUID().toString().substring(0, 6);
        UUID pmId = seedUser(jdbc, "PMV-" + tag, "pmv_" + tag, "PM");
        UUID opId = seedUser(jdbc, "OPV-" + tag, "opv_" + tag, "OPERATOR");
        UUID qcId = seedUser(jdbc, "QCV-" + tag, "qcv_" + tag, "QC");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Vol Sec')", secId, "SV-" + tag);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), opId, secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qcId, secId);

        UUID opDefId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Vol Op', ?, 'IN_HOUSE')",
                opDefId, "OPV-" + tag, secId);

        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SCV-" + tag, pmId);

        List<VolBatch> batches = new ArrayList<>(batchCount);
        for (int b = 0; b < batchCount; b++) {
            UUID prodId = UUID.randomUUID();
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)", prodId, "ProdV-" + tag + "-" + b);
            UUID scProductId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                    scProductId, scId, prodId, pieceCount);
            UUID stepId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                    stepId, scId, scProductId, opDefId);

            List<UUID> paramIds = new ArrayList<>(paramCount);
            for (int p = 0; p < paramCount; p++) {
                UUID pid = UUID.randomUUID();
                paramIds.add(pid);
                jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, ?, ?, 'DYNAMIC', 'NUMERIC', ?, FALSE)",
                        pid, scId, scProductId, stepId, "P" + p, "Param " + p, p + 1);
                jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 10.0, 20.0, 15.0, ?)",
                        UUID.randomUUID(), scId, scProductId, stepId, pid, pmId);
            }

            List<UUID> poIds = new ArrayList<>(pieceCount);
            for (int i = 1; i <= pieceCount; i++) {
                UUID pieceId = UUID.randomUUID();
                jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                        pieceId, scId, scProductId, "SCV-" + tag + "-" + b + "/" + i, i);
                UUID poId = UUID.randomUUID();
                poIds.add(poId);
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'QC_PENDING')",
                        poId, scId, pieceId, stepId);
            }
            batches.add(new VolBatch(scProductId, stepId, paramIds, poIds));
        }

        // One operator batch (150x15) to prove 25.7 markValuesSubmitted
        UUID opProdId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)", opProdId, "ProdOpV-" + tag);
        UUID opScProdId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                opScProdId, scId, opProdId, pieceCount);
        UUID opStepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                opStepId, scId, opScProdId, opDefId);
        List<UUID> opParamIds = new ArrayList<>(paramCount);
        for (int p = 0; p < paramCount; p++) {
            UUID pid = UUID.randomUUID();
            opParamIds.add(pid);
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, ?, ?, 'DYNAMIC', 'NUMERIC', ?, FALSE)",
                    pid, scId, opScProdId, opStepId, "OP" + p, "OpParam " + p, p + 1);
            jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 10.0, 20.0, 15.0, ?)",
                    UUID.randomUUID(), scId, opScProdId, opStepId, pid, pmId);
        }
        List<UUID> opBatchPoIds = new ArrayList<>(pieceCount);
        for (int i = 1; i <= pieceCount; i++) {
            UUID pieceId = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                    pieceId, scId, opScProdId, "SCV-OP-" + tag + "/" + i, i);
            UUID poId = UUID.randomUUID();
            opBatchPoIds.add(poId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, started_by, started_at, version) VALUES (?, ?, ?, ?, 1, 'OPENED', ?, NOW(), 1)",
                    poId, scId, pieceId, opStepId, opId);
            for (UUID pid : opParamIds) {
                jdbc.update("INSERT INTO operator_values (id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id, status, val_numeric, result) VALUES (?, ?, ?, ?, ?, ?, 'DRAFT', 15.0, 'PASS')",
                        UUID.randomUUID(), scId, pieceId, poId, opStepId, pid);
            }
        }
        UUID opEntryId = UUID.randomUUID();
        jdbc.update("INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                opEntryId, scId, opScProdId, opStepId, opDefId, opId, java.sql.Date.valueOf(LocalDate.now()), pmId);

        StepTolerancesReadPort tolerancesPort = id -> List.of();
        return new VolFixture(pmId, opDefId, batches, opEntryId, opBatchPoIds, tolerancesPort,
                new AuthenticatedUser(opId, "opv_" + tag, List.of("OPERATOR"), false),
                new AuthenticatedUser(qcId, "qcv_" + tag, List.of("QC"), false));
    }

    private static void seedBackgroundValues(
            JdbcTemplate jdbc, UUID pmId, UUID opDefId, int pieceCount, int paramCount) {
        int batchQty = 150;
        int scProductCount = (pieceCount + batchQty - 1) / batchQty;
        String hexPrefix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        UUID bgScId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ARCHIVED', ?)",
                bgScId, "SC-BG-" + hexPrefix, pmId);

        for (int b = 1; b <= scProductCount; b++) {
            UUID bgProdId = UUID.fromString("a2" + hexPrefix + "-0000-4000-8000-" + String.format("%012x", b));
            UUID bgScProductId = UUID.fromString("a0" + hexPrefix + "-0000-4000-8000-" + String.format("%012x", b));
            UUID bgStepId = UUID.fromString("a1" + hexPrefix + "-0000-4000-8000-" + String.format("%012x", b));
            int qty = (b == scProductCount && pieceCount % batchQty != 0) ? (pieceCount % batchQty) : batchQty;
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, ?, TRUE)",
                    bgProdId, "BG-" + hexPrefix + "-" + b);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                    bgScProductId, bgScId, bgProdId, qty);
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                    bgStepId, bgScId, bgScProductId, opDefId);
        }

        jdbc.update("""
                INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional)
                SELECT ('b0' || ? || '-' || lpad(to_hex(b), 4, '0') || '-4000-8000-' || lpad(to_hex(p), 12, '0'))::uuid,
                       ?,
                       ('a0' || ? || '-0000-4000-8000-' || lpad(to_hex(b), 12, '0'))::uuid,
                       ('a1' || ? || '-0000-4000-8000-' || lpad(to_hex(b), 12, '0'))::uuid,
                       'BG' || p, 'BG Param ' || p, 'DYNAMIC', 'NUMERIC', p, FALSE
                FROM generate_series(1, ?) AS b CROSS JOIN generate_series(1, ?) AS p
                """, hexPrefix, bgScId, hexPrefix, hexPrefix, scProductCount, paramCount);

        jdbc.update("""
                INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status)
                SELECT ('c0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ?,
                       ('a0' || ? || '-0000-4000-8000-' || lpad(to_hex(((g - 1) / ?) + 1), 12, '0'))::uuid,
                       'BG-' || ? || '/' || lpad(g::text, 6, '0'),
                       ((g - 1) % ?) + 1,
                       'COMPLETED'
                FROM generate_series(1, ?) AS g
                """, hexPrefix, bgScId, hexPrefix, batchQty, hexPrefix, batchQty, pieceCount);

        jdbc.update("""
                INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status)
                SELECT ('d0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ?,
                       ('c0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('a1' || ? || '-0000-4000-8000-' || lpad(to_hex(((g - 1) / ?) + 1), 12, '0'))::uuid,
                       1, 'PASSED'
                FROM generate_series(1, ?) AS g
                """, hexPrefix, bgScId, hexPrefix, hexPrefix, batchQty, pieceCount);

        jdbc.update("""
                INSERT INTO qc_inspections (id, sc_id, piece_id, piece_operation_id, inspector_id, decision, inspected_at)
                SELECT ('e0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ?,
                       ('c0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('d0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ?, 'PASSED', NOW()
                FROM generate_series(1, ?) AS g
                """, hexPrefix, bgScId, hexPrefix, hexPrefix, pmId, pieceCount);

        jdbc.update("""
                INSERT INTO operator_values (
                    id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id,
                    status, val_numeric, judged_min, judged_max, judged_target, result, submitted_by, submitted_at
                )
                SELECT ('f0' || ? || '-0000-4000-8000-' || lpad(to_hex((g - 1) * ? + p), 12, '0'))::uuid,
                       ?,
                       ('c0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('d0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('a1' || ? || '-0000-4000-8000-' || lpad(to_hex(((g - 1) / ?) + 1), 12, '0'))::uuid,
                       ('b0' || ? || '-' || lpad(to_hex(((g - 1) / ?) + 1), 4, '0') || '-4000-8000-' || lpad(to_hex(p), 12, '0'))::uuid,
                       'SUBMITTED', 15.0, 10.0, 20.0, 15.0, 'PASS', ?, NOW()
                FROM generate_series(1, ?) AS g CROSS JOIN generate_series(1, ?) AS p
                """, hexPrefix, paramCount, bgScId, hexPrefix, hexPrefix, hexPrefix, batchQty, hexPrefix, batchQty, pmId, pieceCount, paramCount);

        jdbc.update("""
                INSERT INTO measurement_values (
                    id, sc_id, qc_inspection_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id,
                    status, val_numeric, judged_min, judged_max, judged_target, result, recorded_by, recorded_at, submitted_by, submitted_at
                )
                SELECT ('f1' || ? || '-0000-4000-8000-' || lpad(to_hex((g - 1) * ? + p), 12, '0'))::uuid,
                       ?,
                       ('e0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('c0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('d0' || ? || '-0000-4000-8000-' || lpad(to_hex(g), 12, '0'))::uuid,
                       ('a1' || ? || '-0000-4000-8000-' || lpad(to_hex(((g - 1) / ?) + 1), 12, '0'))::uuid,
                       ('b0' || ? || '-' || lpad(to_hex(((g - 1) / ?) + 1), 4, '0') || '-4000-8000-' || lpad(to_hex(p), 12, '0'))::uuid,
                       'SUBMITTED', 15.0, 10.0, 20.0, 15.0, 'PASS', ?, NOW(), ?, NOW()
                FROM generate_series(1, ?) AS g CROSS JOIN generate_series(1, ?) AS p
                """, hexPrefix, paramCount, bgScId, hexPrefix, hexPrefix, hexPrefix, hexPrefix, batchQty, hexPrefix, batchQty, pmId, pmId, pieceCount, paramCount);
    }

    private static OperatorExecutionService createOperatorService(JdbcTemplate jdbc, TransactionTemplate tx) {
        AuditService audit = AuditService.forJdbc(jdbc, MAPPER);
        IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
        InMemoryFileStorage mem = new InMemoryFileStorage();
        StorageProperties props = new StorageProperties("memory", 1024L * 1024L, Duration.ofMinutes(5), 20, null, null);
        return new OperatorExecutionService(
                new JdbcOperatorExecutionRepository(providerOf(jdbc)),
                idem, audit, MAPPER, Clock.systemUTC(),
                null, mem, FileService.forJdbc(mem, providerOf(jdbc)), props, tx);
    }

    private static QcExecutionService createQcService(
            JdbcTemplate jdbc, TransactionTemplate tx, StepTolerancesReadPort tolerancesPort) {
        AuditService audit = AuditService.forJdbc(jdbc, MAPPER);
        IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
        SectionScopeResolver scopeResolver = createScopeResolver(jdbc);
        DailyPriorityEntryCompletionPort completionPort = new DailyPriorityEntryCompletionService(
                new JdbcOperatorExecutionRepository(providerOf(jdbc)));
        InMemoryFileStorage mem = new InMemoryFileStorage();
        StorageProperties props = new StorageProperties("memory", 1024L * 1024L, Duration.ofMinutes(5), 20, null, null);
        return new QcExecutionService(
                new JdbcQcExecutionRepository(providerOf(jdbc)),
                scopeResolver, idem, audit, MAPPER, Clock.systemUTC(),
                tolerancesPort, mem,
                FileService.forJdbc(mem, providerOf(jdbc)),
                props, tx, completionPort);
    }

    private static WorklistService createWorklistService(JdbcTemplate jdbc) {
        return new WorklistService(new JdbcWorklistRepository(providerOf(jdbc)), createScopeResolver(jdbc));
    }

    private static SectionScopeResolver createScopeResolver(JdbcTemplate jdbc) {
        PermissionRepository permRepo = new PermissionRepository() {
            @Override public boolean isUserActive(UUID userId) { return true; }
            @Override public Set<String> findRolePermissions(UUID userId) {
                return new HashSet<>(jdbc.queryForList(
                        "SELECT rp.permission FROM user_roles ur JOIN role_permissions rp ON rp.role_id = ur.role_id WHERE ur.user_id = ?",
                        String.class, userId));
            }
            @Override public Map<String, String> findUserOverrides(UUID userId) { return Map.of(); }
            @Override public Set<UUID> findUserSections(UUID userId) {
                return new HashSet<>(jdbc.queryForList(
                        "SELECT section_id FROM user_sections WHERE user_id = ?", UUID.class, userId));
            }
        };
        return new SectionScopeResolver(permRepo);
    }

    private static UUID seedUser(JdbcTemplate jdbc, String name, String login, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active) VALUES (?, ?, ?, 'hash', ?, ?, TRUE)",
                id, name, login, "EMP-" + login, DEPT_ID);
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, role);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", UUID.randomUUID(), id, roleId);
        return id;
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record E2eFixture(
            UUID pmId, UUID scId, UUID scProductId, UUID step1Id, UUID opDef1Id, UUID entryId,
            UUID staticNumId, UUID dynNumId, UUID textId, UUID selectId,
            List<UUID> pieceIds, List<UUID> poStep1Ids, List<UUID> poStep2Ids,
            StepTolerancesReadPort tolerancesPort,
            AuthenticatedUser opActor, AuthenticatedUser qcActor, AuthenticatedUser qcNoSecActor) {
    }

    private record VolBatch(UUID scProductId, UUID stepId, List<UUID> paramIds, List<UUID> poIds) {
    }

    private record VolFixture(
            UUID pmId, UUID opDefId, List<VolBatch> batches,
            UUID opEntryId, List<UUID> opBatchPoIds,
            StepTolerancesReadPort tolerancesPort,
            AuthenticatedUser opActor, AuthenticatedUser qcActor) {
    }
}
