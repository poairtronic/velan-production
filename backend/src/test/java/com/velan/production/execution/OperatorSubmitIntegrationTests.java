package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.execution.api.ApplyToAllRequest;
import com.velan.production.execution.api.OpenPieceOperationsRequest;
import com.velan.production.execution.api.ReviewPieceOperationsRequest;
import com.velan.production.execution.api.ReviewPieceOperationsResponse;
import com.velan.production.execution.api.SaveOperatorGridRequest;
import com.velan.production.execution.api.SubmitPieceOperationsRequest;
import com.velan.production.execution.api.SubmitPieceOperationsResponse;
import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.order.internal.application.TolerancesReadService;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 25.5 DB integration tests (executed at 25.6 Neon gate with V032).
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class OperatorSubmitIntegrationTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Test
    void reviewSubmitImmutableGuardAndCompletionPort() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_5_submit", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedFixture(jdbc, 2, 0);

            JdbcOperatorExecutionRepository repo = new JdbcOperatorExecutionRepository(providerOf(jdbc));
            OperatorExecutionService service = createService(jdbc, tx, repo);
            DailyPriorityEntryCompletionService completion = new DailyPriorityEntryCompletionService(repo);

            tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "open-25-5", f.opActor));

            UUID po1 = f.poIds.get(0);
            UUID po2 = f.poIds.get(1);

            // Save complete values on po1 (with cleared optional TEXT) and incomplete on po2
            tx.executeWithoutResult(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(po1, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("55.0")),
                                    new SaveOperatorGridRequest.CellInput(f.dynNumParamId, MAPPER.readTree("25.0")),
                                    new SaveOperatorGridRequest.CellInput(f.textParamId, MAPPER.readTree("\"\"")))),
                            new SaveOperatorGridRequest.RowInput(po2, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("50.0")))))),
                    f.opActor));

            ReviewPieceOperationsResponse review = service.review(
                    new ReviewPieceOperationsRequest(f.entryId, List.of(po1, po2)), f.opActor);
            assertEquals(1, review.completePieces().size());
            assertEquals(1, review.incompletePieces().size());
            assertEquals(1, review.staticMismatchCount());
            assertEquals(1, review.outOfToleranceCount());

            // Submit batch: po1 transitions to QC_PENDING, po2 remains OPENED
            SubmitPieceOperationsResponse submitResp = tx.execute(s -> service.submit(
                    new SubmitPieceOperationsRequest(f.entryId, List.of(
                            new SubmitPieceOperationsRequest.SubmitRowRef(po1, 2L),
                            new SubmitPieceOperationsRequest.SubmitRowRef(po2, 2L))),
                    "submit-25-5", f.opActor));
            assertNotNull(submitResp);
            assertEquals(1, submitResp.submittedCount());
            assertEquals(1, submitResp.incompleteCount());
            assertEquals("QC_PENDING", submitResp.submittedPieces().getFirst().status());
            assertEquals("OD", submitResp.incompletePieces().getFirst().missingRequiredParameters().getFirst().code());

            // Optional TEXT was blank -> no empty SUBMITTED row stored
            Integer blankTextCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM operator_values WHERE piece_operation_id = ? AND step_parameter_id = ?",
                    Integer.class, po1, f.textParamId);
            assertEquals(0, blankTextCount);

            // Entry stays ACTIVE after submit
            String entryStatus = jdbc.queryForObject(
                    "SELECT status FROM daily_priority_entries WHERE id = ?", String.class, f.entryId);
            assertEquals("ACTIVE", entryStatus);

            // Service rejects save, apply-to-all, and file upload after submit
            assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(po1, 3L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("50.0")))))),
                    f.opActor)));
            assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(s -> service.applyToAll(
                    new ApplyToAllRequest(f.entryId, po2, List.of(
                            new ApplyToAllRequest.TargetRowRef(po1, 3L)), true),
                    f.opActor)));
            MockMultipartFile png = new MockMultipartFile(
                    "file", "sig.png", "image/png",
                    new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01});
            assertThrows(BusinessRuleException.class, () -> service.uploadValueFile(
                    f.entryId, po1, f.textParamId, 3L, png, f.opActor));

            // DB trigger also blocks direct UPDATE of SUBMITTED operator_values row
            assertThrows(DataAccessException.class, () -> jdbc.update(
                    "UPDATE operator_values SET val_numeric = 99.0 WHERE piece_operation_id = ? AND status = 'SUBMITTED'",
                    po1));

            // Completion port does not mark DONE until all piece operations are PASSED/CONCESSION_ACCEPTED/BYPASSED
            Integer doneBefore = tx.execute(s -> completion.markDoneIfCompleted(
                    f.scProductId, f.stepId, f.opActor.userId(), Instant.now()));
            assertEquals(0, doneBefore);

            jdbc.update("UPDATE piece_operations SET status = 'PASSED' WHERE id = ?", po1);
            jdbc.update("UPDATE piece_operations SET status = 'BYPASSED' WHERE id = ?", po2);

            Integer doneAfter = tx.execute(s -> completion.markDoneIfCompleted(
                    f.scProductId, f.stepId, f.opActor.userId(), Instant.now()));
            assertEquals(1, doneAfter);
            String doneStatus = jdbc.queryForObject(
                    "SELECT status FROM daily_priority_entries WHERE id = ?", String.class, f.entryId);
            assertEquals("DONE", doneStatus);
        });
    }

    @Test
    void submitReplayWithSameIdempotencyKeyReturnsSameResultWithNoDuplicateRows() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_5_replay", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedFixture(jdbc, 1, 0);

            JdbcOperatorExecutionRepository repo = new JdbcOperatorExecutionRepository(providerOf(jdbc));
            OperatorExecutionService service = createService(jdbc, tx, repo);

            tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "open-replay", f.opActor));
            UUID poId = f.poIds.getFirst();

            tx.executeWithoutResult(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(poId, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.staticNumParamId, MAPPER.readTree("50.0")),
                                    new SaveOperatorGridRequest.CellInput(f.dynNumParamId, MAPPER.readTree("20.0")))))),
                    f.opActor));

            SubmitPieceOperationsRequest req = new SubmitPieceOperationsRequest(f.entryId, List.of(
                    new SubmitPieceOperationsRequest.SubmitRowRef(poId, 2L)));
            SubmitPieceOperationsResponse first = tx.execute(s -> service.submit(req, "idem-replay-key", f.opActor));
            SubmitPieceOperationsResponse replay = tx.execute(s -> service.submit(req, "idem-replay-key", f.opActor));

            assertEquals(first, replay);
            Integer eventCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM piece_events WHERE piece_operation_id = ? AND event_type = 'OPERATOR_VALUES_SUBMITTED'",
                    Integer.class, poId);
            assertEquals(1, eventCount);
            Integer auditCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'PIECE_OPERATION' AND action = 'STATUS_CHANGE'",
                    Integer.class);
            assertEquals(2, auditCount); // 1 open + 1 submit
        });
    }

    @Test
    void bulkSubmit150By15Scale() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_5_scale", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedFixture(jdbc, 150, 15);

            JdbcOperatorExecutionRepository repo = new JdbcOperatorExecutionRepository(providerOf(jdbc));
            OperatorExecutionService service = createService(jdbc, tx, repo);
            tx.executeWithoutResult(s -> service.open(
                    new OpenPieceOperationsRequest(f.entryId, f.poIds), "open-scale-25-5", f.opActor));

            List<SaveOperatorGridRequest.RowInput> saveRows = new ArrayList<>(150);
            List<SubmitPieceOperationsRequest.SubmitRowRef> submitRefs = new ArrayList<>(150);
            for (UUID poId : f.poIds) {
                List<SaveOperatorGridRequest.CellInput> cells = new ArrayList<>(15);
                for (UUID paramId : f.extraDynamicParamIds) {
                    cells.add(new SaveOperatorGridRequest.CellInput(paramId, MAPPER.readTree("15.0")));
                }
                saveRows.add(new SaveOperatorGridRequest.RowInput(poId, 1L, cells));
                submitRefs.add(new SubmitPieceOperationsRequest.SubmitRowRef(poId, 2L));
            }

            tx.executeWithoutResult(s -> service.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, saveRows), f.opActor));

            SubmitPieceOperationsResponse resp = tx.execute(s -> service.submit(
                    new SubmitPieceOperationsRequest(f.entryId, submitRefs), "submit-scale-25-5", f.opActor));
            assertNotNull(resp);
            assertEquals(150, resp.submittedCount());
            assertEquals(0, resp.incompleteCount());

            Integer submittedValues = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM operator_values WHERE status = 'SUBMITTED'", Integer.class);
            assertEquals(2250, submittedValues);
        });
    }

    private static OperatorExecutionService createService(
            JdbcTemplate jdbc, TransactionTemplate tx, JdbcOperatorExecutionRepository repo) {
        AuditService audit = AuditService.forJdbc(jdbc, MAPPER);
        IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
        InMemoryFileStorage storage = new InMemoryFileStorage();
        FileService fileService = FileService.forJdbc(storage, providerOf(jdbc));
        StorageProperties props = new StorageProperties(
                "memory", 1024L * 1024L, Duration.ofMinutes(5), 20,
                new StorageProperties.LocalConfig("./.data/test"), null);
        TolerancesReadService tolerances = new TolerancesReadService(new JdbcOrderRepository(providerOf(jdbc)));
        return new OperatorExecutionService(
                repo, idem, audit, MAPPER, Clock.systemUTC(),
                tolerances, storage, fileService, props, tx);
    }

    private static Fixture seedFixture(JdbcTemplate jdbc, int pieceCount, int extraDynCount) {
        UUID pmId = seedUser(jdbc, "PM 25.5", "pm_25_5", "PM");
        UUID op1Id = seedUser(jdbc, "Op 25.5", "op_25_5", "OPERATOR");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC25-5', 'Submit Section')", secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                UUID.randomUUID(), op1Id, secId);

        UUID opId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP25-5', 'Grind', ?, 'IN_HOUSE')",
                opId, secId);

        UUID productId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Shaft 25.5', TRUE)", productId);

        UUID purchaseOrderId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-25-5', 'MANUAL', ?)",
                purchaseOrderId, pmId);

        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-25-5', ?, 'MANUAL', 'ACTIVE', ?)",
                scId, purchaseOrderId, pmId);

        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProductId, scId, productId, pieceCount);

        jdbc.update(
                "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, 'Issued for submit test')",
                UUID.randomUUID(), scProductId, scId, pmId);

        UUID stepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                stepId, scId, scProductId, opId);

        UUID staticNumId = UUID.randomUUID();
        UUID dynNumId = UUID.randomUUID();
        UUID textId = UUID.randomUUID();
        List<UUID> extraDynIds = new ArrayList<>();

        if (extraDynCount > 0) {
            for (int i = 0; i < extraDynCount; i++) {
                UUID pid = UUID.randomUUID();
                extraDynIds.add(pid);
                jdbc.update(
                        "INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order, is_optional) VALUES (?, ?, ?, ?, ?, ?, 'DYNAMIC', 'NUMERIC', ?, FALSE)",
                        pid, scId, scProductId, stepId, "D" + i, "Dyn " + i, i + 1);
                jdbc.update(
                        "INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 10.0, 20.0, 15.0, ?)",
                        UUID.randomUUID(), scId, scProductId, stepId, pid, pmId);
            }
        } else {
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
        }

        List<UUID> poIds = new ArrayList<>(pieceCount);
        for (int i = 1; i <= pieceCount; i++) {
            UUID pieceId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION')",
                    pieceId, scId, scProductId, "SC-25-5/Shaft/" + String.format("%03d", i), i);
            UUID poId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')",
                    poId, scId, pieceId, stepId);
            poIds.add(poId);
        }

        UUID entryId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                entryId, scId, scProductId, stepId, opId, op1Id, java.sql.Date.valueOf(LocalDate.now()), pmId);

        return new Fixture(
                entryId, scProductId, stepId, poIds, staticNumId, dynNumId, textId, extraDynIds,
                new AuthenticatedUser(op1Id, "op_25_5", List.of("OPERATOR"), false));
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

    private record Fixture(
            UUID entryId,
            UUID scProductId,
            UUID stepId,
            List<UUID> poIds,
            UUID staticNumParamId,
            UUID dynNumParamId,
            UUID textParamId,
            List<UUID> extraDynamicParamIds,
            AuthenticatedUser opActor) {
    }
}
