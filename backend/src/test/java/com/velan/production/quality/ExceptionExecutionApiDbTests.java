package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.quality.api.AwaitingAssignmentItemResponse;
import com.velan.production.quality.api.DynamicLimitInput;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.AwaitingAssignmentReasonCode;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.api.domain.QcExceptionStatus;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ExceptionExecutionApiDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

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
            try (java.sql.Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
            }
            DataSource ds = new SingleConnectionDataSource(conn, true);
            testBody.accept(ds);
        });
    }

    private record SeedContext(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            JdbcExceptionExecutionRepository repo,
            UUID pmUserId,
            UUID scId,
            UUID scProductId,
            UUID step1Id,
            UUID step2Id,
            UUID extraOpId,
            UUID dynParamId,
            List<UUID> exceptionIds) {
    }

    private SeedContext seedExceptions(DataSource ds, int count, String disposition) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        JdbcExceptionExecutionRepository repo = new JdbcExceptionExecutionRepository(providerOf(jdbc));

        UUID sectionId = UUID.randomUUID();
        UUID pmUserId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID op1Id = UUID.randomUUID();
        UUID op2Id = UUID.randomUUID();
        UUID extraOpId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();
        UUID dynParamId = UUID.randomUUID();

        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Sec')", sectionId, "S-" + sectionId.toString().substring(0, 6));
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', ?, 'h', ?, ?)",
                pmUserId, "pm." + pmUserId.toString().substring(0, 8), "EMP-" + pmUserId.toString().substring(0, 6), DEPT_ID);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op1', ?, 'IN_HOUSE')",
                op1Id, "O1-" + op1Id.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op2', ?, 'IN_HOUSE')",
                op2Id, "O2-" + op2Id.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'ExtraOp', ?, 'IN_HOUSE')",
                extraOpId, "EX-" + extraOpId.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type) VALUES (?, ?, 'Dia', 'DYNAMIC', 'NUMERIC')",
                dynParamId, "DP-" + dynParamId.toString().substring(0, 6));
        jdbc.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (gen_random_uuid(), ?, ?, 1)",
                extraOpId, dynParamId);
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prodId, "Prod-" + prodId.toString().substring(0, 6));
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-" + scId.toString().substring(0, 6), pmUserId);
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)", scProductId, scId, prodId, count);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)",
                step1Id, scId, scProductId, op1Id);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 2, 'OPERATION', ?)",
                step2Id, scId, scProductId, op2Id);

        List<UUID> exIds = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            UUID pieceId = UUID.randomUUID();
            UUID op1Row = UUID.randomUUID();
            UUID op2Row = UUID.randomUUID();
            UUID exId = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED')",
                    pieceId, scId, scProductId, i, "SC-" + scId.toString().substring(0, 6) + "/P/" + String.format("%03d", i));
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PASSED')",
                    op1Row, scId, pieceId, step1Id);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'FAILED')",
                    op2Row, scId, pieceId, step2Id);
            jdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'defect', 'DECIDED', 'PENDING', ?)",
                    exId, scId, pieceId, op2Row, pmUserId);
            jdbc.update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, 'pm decided', ?)",
                    scId, exId, pieceId, op2Row, disposition, pmUserId);
            exIds.add(exId);
        }

        return new SeedContext(jdbc, tx, repo, pmUserId, scId, scProductId, step1Id, step2Id, extraOpId, dynParamId, exIds);
    }

    @Test
    void bulkExtraProcessAndReturnSingleAndAllOrNothingAndAwaitingAssignment() throws Exception {
        runWithV035Schema("velan_297_db", ds -> {
            SeedContext ctxExtra = seedExceptions(ds, 1, "EXTRA_PROCESS");
            Instant now = Instant.now();
            List<ExceptionExecutionResult> extraRes = ctxExtra.tx().execute(status -> ctxExtra.repo().executeExtraProcessBulk(
                    List.of(new ExceptionExecutionCommand(
                            ctxExtra.exceptionIds().get(0),
                            ExecutionType.EXTRA_PROCESS,
                            null,
                            ctxExtra.extraOpId(),
                            "Skim grind",
                            1L,
                            List.of(new DynamicLimitInput(ctxExtra.dynParamId(), new BigDecimal("10.0"), new BigDecimal("10.5"), new BigDecimal("10.2"))))),
                    ctxExtra.pmUserId(),
                    now));
            assertEquals(1, extraRes.size());
            assertEquals(QcExceptionStatus.EXECUTED, extraRes.get(0).status());

            // Awaiting assignment shows EXTRA_PROCESS_AWAITING_ASSIGNMENT
            PageQuery.PageResult<AwaitingAssignmentItemResponse> page1 = ctxExtra.repo().findAwaitingAssignment(
                    ctxExtra.scId(), ctxExtra.scProductId(), AwaitingAssignmentReasonCode.EXTRA_PROCESS_AWAITING_ASSIGNMENT, 0, 50);
            assertEquals(1L, page1.totalElements());
            assertEquals(AwaitingAssignmentReasonCode.EXTRA_PROCESS_AWAITING_ASSIGNMENT, page1.items().get(0).reasonCode());

            // Assign ACTIVE daily_priority_entries -> disappears
            ctxExtra.jdbc().update("INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, CURRENT_DATE, 1, 'ACTIVE', ?)",
                    ctxExtra.scId(), ctxExtra.scProductId(), extraRes.get(0).extraStepId(), ctxExtra.extraOpId(), ctxExtra.pmUserId(), ctxExtra.pmUserId());
            PageQuery.PageResult<AwaitingAssignmentItemResponse> afterAssign = ctxExtra.repo().findAwaitingAssignment(
                    ctxExtra.scId(), ctxExtra.scProductId(), AwaitingAssignmentReasonCode.EXTRA_PROCESS_AWAITING_ASSIGNMENT, 0, 50);
            assertEquals(0L, afterAssign.totalElements());

            // RETURN with DONE daily_priority_entries still appears; ACTIVE hides it
            SeedContext ctxRet = seedExceptions(ds, 2, "RETURN_TO_EARLIER_OPERATION");
            ctxRet.jdbc().update("INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, (SELECT operation_id FROM sc_product_template_steps WHERE id = ?), ?, CURRENT_DATE, 1, 'DONE', ?)",
                    ctxRet.scId(), ctxRet.scProductId(), ctxRet.step1Id(), ctxRet.step1Id(), ctxRet.pmUserId(), ctxRet.pmUserId());
            ctxRet.tx().executeWithoutResult(status -> ctxRet.repo().executeBulk(
                    List.of(
                            new ExceptionExecutionCommand(ctxRet.exceptionIds().get(0), ExecutionType.RETURN, ctxRet.step1Id(), null, null, 1L),
                            new ExceptionExecutionCommand(ctxRet.exceptionIds().get(1), ExecutionType.RETURN, ctxRet.step1Id(), null, null, 1L)),
                    ctxRet.pmUserId(),
                    now));
            PageQuery.PageResult<AwaitingAssignmentItemResponse> retPage = ctxRet.repo().findAwaitingAssignment(
                    ctxRet.scId(), ctxRet.scProductId(), AwaitingAssignmentReasonCode.RETURN_AWAITING_ASSIGNMENT, 0, 1);
            assertEquals(2L, retPage.totalElements());
            assertEquals(1, retPage.items().size());

            // All-or-nothing rollback on bad version
            assertThrows(ConflictException.class, () -> ctxRet.tx().executeWithoutResult(status ->
                    ctxRet.repo().executeBulk(
                            List.of(new ExceptionExecutionCommand(ctxRet.exceptionIds().get(0), ExecutionType.RETURN, ctxRet.step1Id(), null, null, 99L)),
                            ctxRet.pmUserId(),
                            now)));
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_PHASE29_VOLUME", matches = "true")
    void volume150ExtraProcessAnd150Return() throws Exception {
        long t0 = System.nanoTime();
        runWithV035Schema("velan_297_vol", ds -> {
            long tSchema = System.nanoTime();
            Instant now = Instant.now();
            SeedContext extra150 = seedExceptions(ds, 150, "EXTRA_PROCESS");
            long tSeedExtra = System.nanoTime();
            List<ExceptionExecutionCommand> extraCmds = extra150.exceptionIds().stream()
                    .map(id -> new ExceptionExecutionCommand(
                            id, ExecutionType.EXTRA_PROCESS, null, extra150.extraOpId(), "Batch", 1L,
                            List.of(new DynamicLimitInput(extra150.dynParamId(), new BigDecimal("10.0"), new BigDecimal("10.5"), new BigDecimal("10.2")))))
                    .toList();
            List<ExceptionExecutionResult> extraRes = extra150.tx().execute(s ->
                    extra150.repo().executeExtraProcessBulk(extraCmds, extra150.pmUserId(), now));
            long tApiExtra = System.nanoTime();
            assertEquals(150, extraRes.size());
            assertTrue(extra150.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM qc_exceptions WHERE sc_id = ? AND status = 'EXECUTED'",
                    Integer.class, extra150.scId()) == 150);

            long tBeforeSeedRet = System.nanoTime();
            SeedContext ret150 = seedExceptions(ds, 150, "RETURN_TO_EARLIER_OPERATION");
            long tSeedRet = System.nanoTime();
            List<ExceptionExecutionCommand> retCmds = ret150.exceptionIds().stream()
                    .map(id -> new ExceptionExecutionCommand(id, ExecutionType.RETURN, ret150.step1Id(), null, null, 1L))
                    .toList();
            List<ExceptionExecutionResult> retRes = ret150.tx().execute(s ->
                    ret150.repo().executeBulk(retCmds, ret150.pmUserId(), now));
            long tApiRet = System.nanoTime();
            assertEquals(150, retRes.size());
            System.out.printf(
                    "API_VOL_SPLIT schemaMs=%d seedExtraMs=%d apiExtraMs=%d seedReturnMs=%d apiReturnMs=%d totalMs=%d%n",
                    (tSchema - t0) / 1_000_000,
                    (tSeedExtra - tSchema) / 1_000_000,
                    (tApiExtra - tSeedExtra) / 1_000_000,
                    (tSeedRet - tBeforeSeedRet) / 1_000_000,
                    (tApiRet - tSeedRet) / 1_000_000,
                    (tApiRet - t0) / 1_000_000);
        });
    }
}
