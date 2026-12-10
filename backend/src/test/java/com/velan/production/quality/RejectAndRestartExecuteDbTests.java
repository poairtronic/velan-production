package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.application.ExceptionExecutionDispatcherService;
import com.velan.production.quality.internal.application.ExtraProcessExecutionService;
import com.velan.production.quality.internal.application.RejectAndRestartExecutionService;
import com.velan.production.quality.internal.application.ReturnExecutionService;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository.RejectAndRestartOutcome;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExceptionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class RejectAndRestartExecuteDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record SeedContext(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            JdbcExceptionExecutionRepository repo,
            RejectAndRestartExecutionService service,
            ExceptionExecutionDispatcherService dispatcher,
            UUID pmUserId,
            UUID scId,
            UUID scProductId,
            UUID otherProductId,
            UUID op1StepId,
            UUID op2StepId,
            UUID qcStepId,
            List<UUID> pieceIds,
            List<UUID> exceptionIds,
            UUID siblingPieceId,
            UUID otherProductPieceId) {
    }

    private SeedContext seed(DataSource ds, int count, String scStatus, String exStatus, String disposition, String pieceStatus) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        JdbcExceptionExecutionRepository repo = new JdbcExceptionExecutionRepository(providerOf(jdbc));
        AuditService audit = AuditService.forJdbc(jdbc, MAPPER);
        List<Object> publishedEvents = new ArrayList<>();
        ApplicationEventPublisher publisher = publishedEvents::add;
        RejectAndRestartExecutionService rejectService = new RejectAndRestartExecutionService(
                repo, null, null, audit, publisher, null, MAPPER, Clock.systemUTC());
        ExtraProcessExecutionService extraService = new ExtraProcessExecutionService(
                new JdbcQcExceptionRepository(providerOf(jdbc)), repo, null, null, null, audit, MAPPER, Clock.systemUTC());
        ReturnExecutionService returnService = new ReturnExecutionService(
                repo, null, null, audit, MAPPER, Clock.systemUTC());
        ExceptionExecutionDispatcherService dispatcher = new ExceptionExecutionDispatcherService(
                extraService, returnService, rejectService, repo, null);

        UUID sectionId = UUID.randomUUID();
        UUID pmUserId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prod1Id = UUID.randomUUID();
        UUID prod2Id = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID otherProductId = UUID.randomUUID();
        UUID op1Id = UUID.randomUUID();
        UUID op2Id = UUID.randomUUID();
        UUID op3QcId = UUID.randomUUID();
        UUID extraOpId = UUID.randomUUID();

        UUID designStepId = UUID.randomUUID();
        UUID rmStepId = UUID.randomUUID();
        UUID op1StepId = UUID.randomUUID();
        UUID op2StepId = UUID.randomUUID();
        UUID qcStepId = UUID.randomUUID();
        UUID extraStepId = UUID.randomUUID();
        UUID otherStepId = UUID.randomUUID();

        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Sec')",
                sectionId, "S-" + sectionId.toString().substring(0, 6));
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', ?, 'h', ?, ?)",
                pmUserId, "pm." + pmUserId.toString().substring(0, 8), "EMP-" + pmUserId.toString().substring(0, 6), DEPT_ID);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op1', ?, 'IN_HOUSE')",
                op1Id, "O1-" + op1Id.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op2', ?, 'IN_HOUSE')",
                op2Id, "O2-" + op2Id.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'QcOp', ?, 'QC')",
                op3QcId, "OQ-" + op3QcId.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Extra', ?, 'IN_HOUSE')",
                extraOpId, "EX-" + extraOpId.toString().substring(0, 6), sectionId);

        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prod1Id, "Prod1-" + prod1Id.toString().substring(0, 6));
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prod2Id, "Prod2-" + prod2Id.toString().substring(0, 6));
        if ("CANCELLED".equals(scStatus)) {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by, cancel_reason, cancelled_by, cancelled_at) "
                            + "VALUES (?, ?, 'MANUAL', ?, ?, 'Cancelled for test rollback check', ?, NOW())",
                    scId, "SC-" + scId.toString().substring(0, 6), scStatus, pmUserId, pmUserId);
        } else {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', ?, ?)",
                    scId, "SC-" + scId.toString().substring(0, 6), scStatus, pmUserId);
        }
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProductId, scId, prod1Id, Math.min(150, count + 1));
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)",
                otherProductId, scId, prod2Id);

        // Frozen steps: DESIGN + RM + 2 OPERATION + 1 QC (extra step inserted after piece loop)
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 1, 'DESIGN', NULL, FALSE, NULL)",
                designStepId, scId, scProductId);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 2, 'RM', NULL, FALSE, NULL)",
                rmStepId, scId, scProductId);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 3, 'OPERATION', ?, FALSE, NULL)",
                op1StepId, scId, scProductId, op1Id);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 4, 'OPERATION', ?, FALSE, NULL)",
                op2StepId, scId, scProductId, op2Id);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 5, 'QC', ?, FALSE, NULL)",
                qcStepId, scId, scProductId, op3QcId);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE, NULL)",
                otherStepId, scId, otherProductId, op1Id);

        List<UUID> pieceIds = new ArrayList<>(count);
        List<UUID> exceptionIds = new ArrayList<>(count);
        String scTag = "SC-" + scId.toString().substring(0, 6);
        for (int i = 1; i <= count; i++) {
            UUID pieceId = UUID.randomUUID();
            UUID po1Id = UUID.randomUUID();
            UUID po2Id = UUID.randomUUID();
            UUID poQcId = UUID.randomUUID();
            UUID exId = UUID.randomUUID();

            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, ?, FALSE)",
                    pieceId, scId, scProductId, i, scTag + "/PROD1/" + String.format("%03d", i), pieceStatus);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'PASSED', 0)",
                    po1Id, scId, pieceId, op1StepId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'FAILED', 0)",
                    po2Id, scId, pieceId, op2StepId);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'READY', 0)",
                    poQcId, scId, pieceId, qcStepId);
            jdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'out of spec', ?, 'PENDING', ?, 1)",
                    exId, scId, pieceId, po2Id, exStatus, pmUserId);
            jdbc.update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, 'scrap and replace', ?)",
                    scId, exId, pieceId, po2Id, disposition, pmUserId);

            pieceIds.add(pieceId);
            exceptionIds.add(exId);
        }

        // Add an extra/piece-scoped step on piece 1 to verify replacements do NOT copy it
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 6, 'OPERATION', ?, TRUE, ?)",
                extraStepId, scId, scProductId, extraOpId, pieceIds.get(0));

        // Sibling piece in the same product (untouched)
        UUID siblingPieceId = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, 'IN_PRODUCTION', FALSE)",
                siblingPieceId, scId, scProductId, count + 1, scTag + "/PROD1/" + String.format("%03d", count + 1));
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (gen_random_uuid(), ?, ?, ?, 1, 'READY', 0)",
                scId, siblingPieceId, op1StepId);

        // Piece in another product (untouched)
        UUID otherProductPieceId = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, 1, ?, 'IN_PRODUCTION', FALSE)",
                otherProductPieceId, scId, otherProductId, scTag + "/PROD2/001");
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (gen_random_uuid(), ?, ?, ?, 1, 'READY', 0)",
                scId, otherProductPieceId, otherStepId);

        return new SeedContext(jdbc, tx, repo, rejectService, dispatcher, pmUserId, scId, scProductId,
                otherProductId, op1StepId, op2StepId, qcStepId, pieceIds, exceptionIds, siblingPieceId, otherProductPieceId);
    }

    @Test
    void singleAndDepthTwoChainRejectAndRestart() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p30_exec", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            SeedContext ctx = seed(ds, 1, "ACTIVE", "DECIDED", "REJECT_AND_RESTART", "ON_HOLD_QC_FAILED");
            UUID origPieceId = ctx.pieceIds().get(0);
            UUID ex1Id = ctx.exceptionIds().get(0);
            Instant t1 = Instant.parse("2026-12-09T10:00:00Z");

            // Also add a PENDING op on piece 1 via extra step to ensure both READY and PENDING ops cancel
            UUID extraOpRowId = UUID.randomUUID();
            ctx.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, (SELECT id FROM sc_product_template_steps WHERE scoped_piece_id = ?), 1, 'PENDING', 0)",
                    extraOpRowId, ctx.scId(), origPieceId, origPieceId);

            List<RejectAndRestartOutcome> outcomes1 = ctx.tx().execute(s -> ctx.repo().executeRejectAndRestartBulkWithContext(
                    List.of(new ExceptionExecutionCommand(ex1Id, ExecutionType.REJECT_AND_RESTART, null, null, null, 1L)),
                    ctx.pmUserId(), t1));
            assertEquals(1, outcomes1.size());
            UUID r1Id = outcomes1.get(0).result().replacementPieceId();
            assertNotNull(r1Id);
            assertEquals(QcExceptionStatus.EXECUTED, outcomes1.get(0).result().status());

            // Rejected piece & ops
            assertEquals("REJECTED", ctx.jdbc().queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, origPieceId));
            assertEquals("PASSED", ctx.jdbc().queryForObject("SELECT status FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ?", String.class, origPieceId, ctx.op1StepId()));
            assertEquals("FAILED", ctx.jdbc().queryForObject("SELECT status FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ?", String.class, origPieceId, ctx.op2StepId()));
            assertEquals("CANCELLED", ctx.jdbc().queryForObject("SELECT status FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ?", String.class, origPieceId, ctx.qcStepId()));
            assertEquals("CANCELLED", ctx.jdbc().queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, extraOpRowId));

            // Replacement R1 piece & ops (only OPERATION and QC non-extra steps = 3 ops, all PENDING)
            Map<String, Object> r1Row = ctx.jdbc().queryForMap("SELECT status, is_replacement, serial_no, serial_number FROM pieces WHERE id = ?", r1Id);
            assertEquals("AWAITING_REPLACEMENT_RELEASE", r1Row.get("status"));
            assertEquals(Boolean.TRUE, r1Row.get("is_replacement"));
            assertEquals(3, ((Number) r1Row.get("serial_no")).intValue());
            String scTag = "SC-" + ctx.scId().toString().substring(0, 6);
            assertEquals(scTag + "/PROD1/001-R1", r1Row.get("serial_number"));
            assertEquals(3, ctx.jdbc().queryForObject("SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND status = 'PENDING'", Integer.class, r1Id));

            // Lineage, exception, piece_events, no outbox_events
            Map<String, Object> lin1 = ctx.jdbc().queryForMap("SELECT original_piece_id, replacement_piece_id, lineage_depth FROM piece_replacement_lineage WHERE qc_exception_id = ?", ex1Id);
            assertEquals(origPieceId, lin1.get("original_piece_id"));
            assertEquals(r1Id, lin1.get("replacement_piece_id"));
            assertEquals(1, ((Number) lin1.get("lineage_depth")).intValue());

            Map<String, Object> ex1Row = ctx.jdbc().queryForMap("SELECT status, replacement_piece_id, executed_by, executed_at FROM qc_exceptions WHERE id = ?", ex1Id);
            assertEquals("EXECUTED", ex1Row.get("status"));
            assertEquals(r1Id, ex1Row.get("replacement_piece_id"));
            assertEquals(ctx.pmUserId(), ex1Row.get("executed_by"));
            assertNotNull(ex1Row.get("executed_at"));

            assertEquals(1, ctx.jdbc().queryForObject("SELECT COUNT(*) FROM piece_events WHERE piece_id = ? AND event_type = 'PIECE_REJECTED'", Integer.class, origPieceId));
            assertEquals(1, ctx.jdbc().queryForObject("SELECT COUNT(*) FROM piece_events WHERE piece_id = ? AND event_type = 'REPLACEMENT_PIECE_CREATED'", Integer.class, r1Id));
            assertEquals(0, ctx.jdbc().queryForObject("SELECT COUNT(*) FROM outbox_events WHERE sc_id = ?", Integer.class, ctx.scId()));

            // Sibling and other product untouched
            assertEquals("IN_PRODUCTION", ctx.jdbc().queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, ctx.siblingPieceId()));
            assertEquals("IN_PRODUCTION", ctx.jdbc().queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, ctx.otherProductPieceId()));

            // Depth 2: set R1 to ON_HOLD_QC_FAILED with a DECIDED exception -> produces -R2 on same base
            ctx.jdbc().update("UPDATE pieces SET status = 'ON_HOLD_QC_FAILED' WHERE id = ?", r1Id);
            UUID r1Op2Id = ctx.jdbc().queryForObject("SELECT id FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ?", UUID.class, r1Id, ctx.op2StepId());
            ctx.jdbc().update("UPDATE piece_operations SET status = 'FAILED' WHERE id = ?", r1Op2Id);
            UUID ex2Id = UUID.randomUUID();
            ctx.jdbc().update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'second fail', 'DECIDED', 'PENDING', ?, 1)",
                    ex2Id, ctx.scId(), r1Id, r1Op2Id, ctx.pmUserId());
            ctx.jdbc().update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 'REJECT_AND_RESTART', 'second reject', ?)",
                    ctx.scId(), ex2Id, r1Id, r1Op2Id, ctx.pmUserId());

            List<RejectAndRestartOutcome> outcomes2 = ctx.tx().execute(s -> ctx.repo().executeRejectAndRestartBulkWithContext(
                    List.of(new ExceptionExecutionCommand(ex2Id, ExecutionType.REJECT_AND_RESTART, null, null, null, 1L)),
                    ctx.pmUserId(), t1.plusSeconds(60)));
            UUID r2Id = outcomes2.get(0).result().replacementPieceId();
            assertEquals(scTag + "/PROD1/001-R2", ctx.jdbc().queryForObject("SELECT serial_number FROM pieces WHERE id = ?", String.class, r2Id));
            assertEquals(4, ctx.jdbc().queryForObject("SELECT serial_no FROM pieces WHERE id = ?", Integer.class, r2Id));
            assertEquals(2, ctx.jdbc().queryForObject("SELECT lineage_depth FROM piece_replacement_lineage WHERE replacement_piece_id = ?", Integer.class, r2Id));

            // Unique serial constraints hold at DB level
            assertThrows(DataIntegrityViolationException.class, () -> ctx.jdbc().update(
                    "INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, 4, 'UNIQUE-TEST', 'AWAITING_REPLACEMENT_RELEASE', TRUE)",
                    UUID.randomUUID(), ctx.scId(), ctx.scProductId()));
            assertThrows(DataIntegrityViolationException.class, () -> ctx.jdbc().update(
                    "INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, 99, ?, 'AWAITING_REPLACEMENT_RELEASE', TRUE)",
                    UUID.randomUUID(), ctx.scId(), ctx.scProductId(), scTag + "/PROD1/001-R2"));
        });
    }

    @Test
    void bulk150ViaDispatcherAndInvalidStatesRollbackCleanly() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p30_bulk", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            SeedContext bulkCtx = seed(ds, 150, "ACTIVE", "DECIDED", "REJECT_AND_RESTART", "ON_HOLD_QC_FAILED");
            AuthenticatedUser actor = new AuthenticatedUser(bulkCtx.pmUserId(), "pm", List.of("PM"), true);

            List<ExceptionExecutionCommand> cmds = bulkCtx.exceptionIds().stream()
                    .map(id -> new ExceptionExecutionCommand(id, ExecutionType.REJECT_AND_RESTART, null, null, null, 1L))
                    .toList();
            List<ExceptionExecutionResult> results = bulkCtx.tx().execute(
                    s -> bulkCtx.dispatcher().executeBulk(cmds, "bulk-150-key", actor));
            assertEquals(150, results.size());
            assertEquals(150, bulkCtx.jdbc().queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ? AND status = 'REJECTED'", Integer.class, bulkCtx.scId()));
            assertEquals(150, bulkCtx.jdbc().queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ? AND status = 'AWAITING_REPLACEMENT_RELEASE' AND is_replacement = TRUE", Integer.class, bulkCtx.scId()));
            assertEquals(150, bulkCtx.jdbc().queryForObject("SELECT COUNT(*) FROM piece_replacement_lineage WHERE sc_id = ? AND lineage_depth = 1", Integer.class, bulkCtx.scId()));
            assertEquals(0, bulkCtx.jdbc().queryForObject("SELECT COUNT(*) FROM outbox_events WHERE sc_id = ?", Integer.class, bulkCtx.scId()));

            // Invalid cases write nothing:
            // 1) Not DECIDED
            SeedContext openEx = seed(ds, 1, "ACTIVE", "OPEN", "REJECT_AND_RESTART", "ON_HOLD_QC_FAILED");
            assertThrows(ConflictException.class, () -> openEx.tx().executeWithoutResult(s ->
                    openEx.repo().executeRejectAndRestartBulkWithContext(
                            List.of(new ExceptionExecutionCommand(openEx.exceptionIds().get(0), ExecutionType.REJECT_AND_RESTART, null, null, null, 1L)),
                            openEx.pmUserId(), Instant.now())));
            assertEquals(0, openEx.jdbc().queryForObject("SELECT COUNT(*) FROM piece_replacement_lineage WHERE sc_id = ?", Integer.class, openEx.scId()));

            // 2) Wrong disposition
            SeedContext wrongDisp = seed(ds, 1, "ACTIVE", "DECIDED", "CONTINUE", "ON_HOLD_QC_FAILED");
            assertThrows(ConflictException.class, () -> wrongDisp.tx().executeWithoutResult(s ->
                    wrongDisp.repo().executeRejectAndRestartBulkWithContext(
                            List.of(new ExceptionExecutionCommand(wrongDisp.exceptionIds().get(0), ExecutionType.REJECT_AND_RESTART, null, null, null, 1L)),
                            wrongDisp.pmUserId(), Instant.now())));
            assertEquals(0, wrongDisp.jdbc().queryForObject("SELECT COUNT(*) FROM piece_replacement_lineage WHERE sc_id = ?", Integer.class, wrongDisp.scId()));

            // 3) Piece not ON_HOLD_QC_FAILED
            SeedContext wrongPiece = seed(ds, 1, "ACTIVE", "DECIDED", "REJECT_AND_RESTART", "IN_PRODUCTION");
            assertThrows(ConflictException.class, () -> wrongPiece.tx().executeWithoutResult(s ->
                    wrongPiece.repo().executeRejectAndRestartBulkWithContext(
                            List.of(new ExceptionExecutionCommand(wrongPiece.exceptionIds().get(0), ExecutionType.REJECT_AND_RESTART, null, null, null, 1L)),
                            wrongPiece.pmUserId(), Instant.now())));
            assertEquals(0, wrongPiece.jdbc().queryForObject("SELECT COUNT(*) FROM piece_replacement_lineage WHERE sc_id = ?", Integer.class, wrongPiece.scId()));

            // 4) Started operation (OPENED) on piece
            SeedContext startedOp = seed(ds, 1, "ACTIVE", "DECIDED", "REJECT_AND_RESTART", "ON_HOLD_QC_FAILED");
            startedOp.jdbc().update("UPDATE piece_operations SET status = 'OPENED' WHERE piece_id = ? AND snapshot_step_id = ?",
                    startedOp.pieceIds().get(0), startedOp.qcStepId());
            assertThrows(ConflictException.class, () -> startedOp.tx().executeWithoutResult(s ->
                    startedOp.repo().executeRejectAndRestartBulkWithContext(
                            List.of(new ExceptionExecutionCommand(startedOp.exceptionIds().get(0), ExecutionType.REJECT_AND_RESTART, null, null, null, 1L)),
                            startedOp.pmUserId(), Instant.now())));
            assertEquals(0, startedOp.jdbc().queryForObject("SELECT COUNT(*) FROM piece_replacement_lineage WHERE sc_id = ?", Integer.class, startedOp.scId()));

            // 5) SC not ACTIVE
            SeedContext inactiveSc = seed(ds, 1, "CANCELLED", "DECIDED", "REJECT_AND_RESTART", "ON_HOLD_QC_FAILED");
            assertThrows(ConflictException.class, () -> inactiveSc.tx().executeWithoutResult(s ->
                    inactiveSc.repo().executeRejectAndRestartBulkWithContext(
                            List.of(new ExceptionExecutionCommand(inactiveSc.exceptionIds().get(0), ExecutionType.REJECT_AND_RESTART, null, null, null, 1L)),
                            inactiveSc.pmUserId(), Instant.now())));
            assertEquals(0, inactiveSc.jdbc().queryForObject("SELECT COUNT(*) FROM piece_replacement_lineage WHERE sc_id = ?", Integer.class, inactiveSc.scId()));
        });
    }

    @Test
    void concurrentBulkRejectAndRestartOnSameProductPreservesUniqueSerials() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p30_concurrent", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            SeedContext ctx = seed(ds, 10, "ACTIVE", "DECIDED", "REJECT_AND_RESTART", "ON_HOLD_QC_FAILED");

            List<ExceptionExecutionCommand> batchA = ctx.exceptionIds().subList(0, 5).stream()
                    .map(id -> new ExceptionExecutionCommand(id, ExecutionType.REJECT_AND_RESTART, null, null, null, 1L))
                    .toList();
            List<ExceptionExecutionCommand> batchB = ctx.exceptionIds().subList(5, 10).stream()
                    .map(id -> new ExceptionExecutionCommand(id, ExecutionType.REJECT_AND_RESTART, null, null, null, 1L))
                    .toList();

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try {
                Future<List<RejectAndRestartOutcome>> fA = pool.submit(() -> {
                    ready.countDown();
                    go.await(10, TimeUnit.SECONDS);
                    return ctx.tx().execute(s -> ctx.repo().executeRejectAndRestartBulkWithContext(
                            batchA, ctx.pmUserId(), Instant.now()));
                });
                Future<List<RejectAndRestartOutcome>> fB = pool.submit(() -> {
                    ready.countDown();
                    go.await(10, TimeUnit.SECONDS);
                    return ctx.tx().execute(s -> ctx.repo().executeRejectAndRestartBulkWithContext(
                            batchB, ctx.pmUserId(), Instant.now()));
                });

                assertTrue(ready.await(10, TimeUnit.SECONDS));
                go.countDown();

                List<RejectAndRestartOutcome> outA = fA.get(30, TimeUnit.SECONDS);
                List<RejectAndRestartOutcome> outB = fB.get(30, TimeUnit.SECONDS);
                assertEquals(5, outA.size());
                assertEquals(5, outB.size());

                List<Map<String, Object>> replacements = ctx.jdbc().queryForList("""
                        SELECT serial_no, serial_number
                        FROM pieces
                        WHERE sc_product_id = ? AND is_replacement = TRUE
                        ORDER BY serial_no
                        """, ctx.scProductId());
                assertEquals(10, replacements.size());

                Set<Integer> serialNos = new HashSet<>();
                Set<String> serialNumbers = new HashSet<>();
                for (Map<String, Object> row : replacements) {
                    serialNos.add(((Number) row.get("serial_no")).intValue());
                    serialNumbers.add((String) row.get("serial_number"));
                }
                assertEquals(10, serialNos.size());
                assertEquals(10, serialNumbers.size());
                assertEquals(12, serialNos.stream().mapToInt(i -> i).min().orElseThrow());
                assertEquals(21, serialNos.stream().mapToInt(i -> i).max().orElseThrow());
            } finally {
                pool.shutdownNow();
            }
        });
    }
}
