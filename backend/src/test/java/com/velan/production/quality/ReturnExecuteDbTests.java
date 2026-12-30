package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.application.ReturnExecutionService;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 29.8 DB gate for the Phase 29.6 RETURN execute path (single + bulk).
 *
 * Fixtures use the schema-valid pm_dispositions value RETURN_TO_EARLIER_OPERATION
 * (V017). Production JdbcExceptionExecutionRepository currently compares the
 * stored value to the Java enum literal 'RETURN', so the happy-path tests are
 * expected to fail with "disposition must be RETURN" until that mapping is fixed.
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ReturnExecuteDbTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");
    private static final String DB_RETURN = "RETURN_TO_EARLIER_OPERATION";

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record PieceCase(UUID pieceId, UUID failedOpId, UUID exceptionId) {
    }

    private record Fixture(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            ReturnExecutionService service,
            UUID scId,
            UUID scProductId,
            UUID pmId,
            UUID step1Id,
            UUID step2Id,
            UUID step3Id,
            UUID step4Id) {

        PieceCase addFailedPiece(int serialNo, int failedStepOrder) {
            UUID pieceId = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                            + "VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED')",
                    pieceId, scId, scProductId, serialNo, "SN-" + pieceId.toString().substring(0, 12));
            UUID[] steps = {step1Id, step2Id, step3Id, step4Id};
            UUID failedOpId = null;
            for (int i = 0; i < steps.length; i++) {
                UUID opId = UUID.randomUUID();
                String status = (i + 1 == failedStepOrder) ? "FAILED" : (i + 1 < failedStepOrder ? "PASSED" : "PENDING");
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                                + "VALUES (?, ?, ?, ?, 1, ?)",
                        opId, scId, pieceId, steps[i], status);
                if (i + 1 == failedStepOrder) {
                    failedOpId = opId;
                }
            }
            UUID exceptionId = UUID.randomUUID();
            jdbc.update("INSERT INTO qc_exceptions "
                            + "(id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'dimension out', 'DECIDED', 'PENDING', ?)",
                    exceptionId, scId, pieceId, failedOpId, pmId);
            jdbc.update("INSERT INTO pm_dispositions "
                            + "(id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, 'rework required', ?)",
                    scId, exceptionId, pieceId, failedOpId, DB_RETURN, pmId);
            return new PieceCase(pieceId, failedOpId, exceptionId);
        }

        UUID addExtraStep(UUID pieceId, int stepOrder) {
            UUID stepId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps "
                            + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id, "
                            + " is_extra_process, scoped_piece_id) "
                            + "VALUES (?, ?, ?, NULL, ?, 'OPERATION', ?, TRUE, ?)",
                    stepId, scId, scProductId, stepOrder,
                    jdbc.queryForObject("SELECT operation_id FROM sc_product_template_steps WHERE id = ?",
                            UUID.class, step2Id), pieceId);
            return stepId;
        }
    }

    private Fixture createFixture(DataSource ds, boolean step2Vendor) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        UUID pmId = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES (?, 'PM', ?, 'h', ?, ?)",
                pmId, "pm." + pmId.toString().substring(0, 8), "EMP-" + pmId.toString().substring(0, 8), DEPT_ID);

        UUID scId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", productId, "Prod-" + productId.toString().substring(0, 6));
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-" + scId.toString().substring(0, 8), pmId);
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)",
                scProductId, scId, productId);

        UUID sectionId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Return execute section')",
                sectionId, "SEC-" + sectionId.toString().substring(0, 6));

        UUID[] operationIds = new UUID[4];
        for (int i = 0; i < 4; i++) {
            operationIds[i] = UUID.randomUUID();
            String kind = (i == 1 && step2Vendor) ? "VENDOR" : "IN_HOUSE";
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, ?)",
                    operationIds[i], "OP" + (i + 1) + "-" + operationIds[i].toString().substring(0, 6),
                    "Op " + (i + 1), sectionId, kind);
        }

        UUID[] stepIds = new UUID[4];
        for (int i = 0; i < 4; i++) {
            stepIds[i] = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps "
                            + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                            + "VALUES (?, ?, ?, NULL, ?, 'OPERATION', ?)",
                    stepIds[i], scId, scProductId, i + 1, operationIds[i]);
        }

        ReturnExecutionService service = new ReturnExecutionService(
                new JdbcExceptionExecutionRepository(providerOf(jdbc)),
                null,
                null,
                AuditService.forJdbc(jdbc, MAPPER),
                MAPPER,
                Clock.systemUTC());
        return new Fixture(jdbc, tx, service, scId, scProductId, pmId,
                stepIds[0], stepIds[1], stepIds[2], stepIds[3]);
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
            useSchema(conn, schema);
            testBody.accept(new SingleConnectionDataSource(conn, true));
        });
    }

    private static void useSchema(Connection conn, String schema) throws Exception {
        try (Statement st = conn.createStatement()) {
            st.execute("SET search_path TO " + schema);
        }
    }

    private static AuthenticatedUser pm(UUID pmId) {
        return new AuthenticatedUser(pmId, "pm", List.of("PM"), false);
    }

    @Test
    void singleReturnSupersedesRewindRangeAndCreatesAttemptTwo() throws Exception {
        runWithV035Schema("velan_p298_ret", ds -> {
            Fixture f = createFixture(ds, false);
            PieceCase c = f.addFailedPiece(1, 3);
            Instant now = Instant.parse("2026-12-09T10:00:00Z");

            List<ExceptionExecutionResult> results = f.tx().execute(s -> f.service().executeBulk(
                    List.of(new ExceptionExecutionCommand(c.exceptionId(), ExecutionType.RETURN,
                            f.step1Id(), null, null, 1L)),
                    "ret-single", pm(f.pmId())));

            assertEquals(1, results.size());
            assertEquals(ExecutionType.RETURN, results.get(0).executionType());
            assertEquals(f.step1Id(), results.get(0).targetSnapshotStepId());
            assertNotNull(results.get(0).executedAt());

            assertEquals("SUPERSEDED", f.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, c.failedOpId()));
            assertEquals(3, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND attempt_no = 1 AND status = 'SUPERSEDED'",
                    Integer.class, c.pieceId()));
            assertEquals(1, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? "
                            + "AND attempt_no = 2 AND status = 'READY'",
                    Integer.class, c.pieceId(), f.step1Id()));
            assertEquals(2, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND attempt_no = 2 AND status = 'PENDING'",
                    Integer.class, c.pieceId()));
            assertEquals("EXECUTED", f.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, c.exceptionId()));
            assertEquals(f.step1Id(), f.jdbc().queryForObject(
                    "SELECT target_snapshot_step_id FROM qc_exceptions WHERE id = ?", UUID.class, c.exceptionId()));
            assertEquals(f.pmId(), f.jdbc().queryForObject(
                    "SELECT executed_by FROM qc_exceptions WHERE id = ?", UUID.class, c.exceptionId()));
            assertEquals("IN_PRODUCTION_REWORK", f.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, c.pieceId()));
            assertTrue(f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_events WHERE piece_id = ? AND event_type = 'RETURN_TO_OPERATION_EXECUTED'",
                    Integer.class, c.pieceId()) >= 1);
            assertTrue(now.isBefore(Instant.now().plusSeconds(60)));
        });
    }

    @Test
    void returnToSameFailedStepIsAllowed() throws Exception {
        runWithV035Schema("velan_p298_ret_same", ds -> {
            Fixture f = createFixture(ds, false);
            PieceCase c = f.addFailedPiece(1, 3);

            f.tx().executeWithoutResult(s -> f.service().executeBulk(
                    List.of(new ExceptionExecutionCommand(c.exceptionId(), ExecutionType.RETURN,
                            f.step3Id(), null, null, 1L)),
                    "ret-same", pm(f.pmId())));

            assertEquals("SUPERSEDED", f.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, c.failedOpId()));
            assertEquals(1, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? "
                            + "AND attempt_no = 2 AND status = 'READY'",
                    Integer.class, c.pieceId(), f.step3Id()));
            assertEquals(0, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id IN (?, ?) "
                            + "AND attempt_no = 2",
                    Integer.class, c.pieceId(), f.step1Id(), f.step2Id()));
        });
    }

    @Test
    void returnSkipsExtraProcessRowsInRange() throws Exception {
        runWithV035Schema("velan_p298_ret_extra", ds -> {
            Fixture f = createFixture(ds, false);
            PieceCase c = f.addFailedPiece(1, 3);
            UUID extraStepId = f.addExtraStep(c.pieceId(), 2);
            UUID extraOpId = UUID.randomUUID();
            f.jdbc().update("INSERT INTO piece_operations "
                            + "(id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PENDING')",
                    extraOpId, f.scId(), c.pieceId(), extraStepId);

            f.tx().executeWithoutResult(s -> f.service().executeBulk(
                    List.of(new ExceptionExecutionCommand(c.exceptionId(), ExecutionType.RETURN,
                            f.step1Id(), null, null, 1L)),
                    "ret-extra", pm(f.pmId())));

            assertEquals("PENDING", f.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, extraOpId),
                    "Q29-13: extra-process rows are history, not re-run by RETURN");
            assertEquals(1, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? AND attempt_no = 2",
                    Integer.class, c.pieceId(), f.step2Id()));
        });
    }

    @Test
    void bulkVendorInRewindRangeIsAllowedAndRewindsAllSteps() throws Exception {
        runWithV035Schema("velan_p298_ret_vendor", ds -> {
            Fixture f = createFixture(ds, true);
            PieceCase a = f.addFailedPiece(1, 3);
            PieceCase b = f.addFailedPiece(2, 3);

            f.tx().executeWithoutResult(s -> f.service().executeBulk(List.of(
                            new ExceptionExecutionCommand(a.exceptionId(), ExecutionType.RETURN,
                                    f.step1Id(), null, null, 1L),
                            new ExceptionExecutionCommand(b.exceptionId(), ExecutionType.RETURN,
                                    f.step1Id(), null, null, 1L)),
                    "ret-vendor", pm(f.pmId())));

            for (PieceCase c : List.of(a, b)) {
                assertEquals("EXECUTED", f.jdbc().queryForObject(
                        "SELECT status FROM qc_exceptions WHERE id = ?", String.class, c.exceptionId()));
                assertEquals("IN_PRODUCTION_REWORK", f.jdbc().queryForObject(
                        "SELECT status FROM pieces WHERE id = ?", String.class, c.pieceId()));
                assertEquals(1, f.jdbc().queryForObject(
                        "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? AND attempt_no = 2 AND status = 'WAITING'",
                        Integer.class, c.pieceId(), f.step1Id()));
                assertEquals(1, f.jdbc().queryForObject(
                        "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? AND attempt_no = 2 AND status = 'PENDING'",
                        Integer.class, c.pieceId(), f.step2Id()));
            }
        });
    }

    @Test
    void bulkBadVersionLeavesEveryRowUntouched() throws Exception {
        runWithV035Schema("velan_p298_ret_version", ds -> {
            Fixture f = createFixture(ds, false);
            PieceCase a = f.addFailedPiece(1, 3);
            PieceCase b = f.addFailedPiece(2, 3);

            assertThrows(ConflictException.class, () -> f.tx().executeWithoutResult(s ->
                    f.service().executeBulk(List.of(
                                    new ExceptionExecutionCommand(a.exceptionId(), ExecutionType.RETURN,
                                            f.step1Id(), null, null, 1L),
                                    new ExceptionExecutionCommand(b.exceptionId(), ExecutionType.RETURN,
                                            f.step1Id(), null, null, 99L)),
                            "ret-version", pm(f.pmId()))));

            for (PieceCase c : List.of(a, b)) {
                assertEquals("DECIDED", f.jdbc().queryForObject(
                        "SELECT status FROM qc_exceptions WHERE id = ?", String.class, c.exceptionId()));
                assertEquals(0, f.jdbc().queryForObject(
                        "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND attempt_no > 1",
                        Integer.class, c.pieceId()));
            }
        });
    }

    @Test
    void bulkValidationRejectsWrongTypeMixedTargetsAndOversize() throws Exception {
        runWithV035Schema("velan_p298_ret_validation", ds -> {
            Fixture f = createFixture(ds, false);
            PieceCase c = f.addFailedPiece(1, 3);
            AuthenticatedUser actor = pm(f.pmId());

            assertThrows(ValidationException.class, () -> f.service().executeBulk(
                    List.of(new ExceptionExecutionCommand(c.exceptionId(), ExecutionType.EXTRA_PROCESS,
                            f.step1Id(), UUID.randomUUID(), null, 1L)),
                    "ret-bad-type", actor));

            PieceCase c2 = f.addFailedPiece(2, 3);
            assertThrows(ValidationException.class, () -> f.service().executeBulk(
                    List.of(new ExceptionExecutionCommand(c.exceptionId(), ExecutionType.RETURN,
                                    f.step1Id(), null, null, 1L),
                            new ExceptionExecutionCommand(c2.exceptionId(), ExecutionType.RETURN,
                                    f.step2Id(), null, null, 1L)),
                    "ret-mixed", actor));

            List<ExceptionExecutionCommand> tooMany = new ArrayList<>();
            for (int i = 0; i < 151; i++) {
                tooMany.add(new ExceptionExecutionCommand(UUID.randomUUID(), ExecutionType.RETURN,
                        f.step1Id(), null, null, 1L));
            }
            assertThrows(ValidationException.class, () -> f.service().executeBulk(tooMany, "ret-151", actor));
        });
    }
}
