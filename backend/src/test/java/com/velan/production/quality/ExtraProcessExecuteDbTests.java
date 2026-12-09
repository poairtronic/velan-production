package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.quality.api.DynamicLimitInput;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.ExceptionExecutionResult;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.application.ExtraProcessExecutionService;
import com.velan.production.quality.internal.application.ExtraProcessExecutionService.MasterOperationInfo;
import com.velan.production.quality.internal.application.ExtraProcessExecutionService.MasterOperationLookup;
import com.velan.production.quality.internal.application.ExtraProcessExecutionService.MasterParameterInfo;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExceptionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * Phase 29.8 DB gate for the Phase 29.2-29.5 EXTRA_PROCESS execute path.
 *
 * The happy-path tests encode the owner-approved contract: a piece-scoped
 * sc_product_template_steps row (same step_order as the failed step), static
 * parameters copied from the master operation, PM-supplied dynamic limits, one
 * READY piece_operations row for that piece, DECIDED -> EXECUTED, and an
 * EXTRA_PROCESS_STARTED piece event.
 *
 * Known blocker (develop-only gate): JdbcExceptionExecutionRepository currently
 * reads operation_parameters.display_order / parameters.expected_text and writes
 * sc_product_step_parameters.parameter_id / display_order, while V006/V003 define
 * position, expected_option_id and source_parameter_id / param_order plus
 * NOT NULL code/name/sc_product_id. Those two happy-path tests are expected to
 * fail until the production SQL is fixed; the validation tests pass without DB
 * writes.
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ExtraProcessExecuteDbTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");
    private static final String STATIC_CODE = "DIA-STATIC";
    private static final String DYNAMIC_CODE = "DIA-DYN";

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record PieceRef(UUID pieceId, UUID failedOpId, UUID exceptionId) {
    }

    private record Fixture(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            UUID pmId,
            UUID scId,
            UUID scProductId,
            UUID step1Id,
            UUID step2Id,
            UUID step3Id,
            UUID extraOpId,
            UUID staticParamId,
            UUID dynParamId,
            PieceRef base) {
    }

    private Fixture createFixture(DataSource ds) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

        UUID sectionId = UUID.randomUUID();
        UUID pmId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();

        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Extra process section')",
                sectionId, "SEC-" + sectionId.toString().substring(0, 6));
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES (?, 'PM', ?, 'h', ?, ?)",
                pmId, "pm." + pmId.toString().substring(0, 8), "EMP-" + pmId.toString().substring(0, 8), DEPT_ID);
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)",
                productId, "Prod-" + productId.toString().substring(0, 6));
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-" + scId.toString().substring(0, 8), pmId);
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 10)",
                scProductId, scId, productId);

        UUID failedOperationId = UUID.randomUUID();
        UUID extraOpId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Failed op', ?, 'IN_HOUSE')",
                failedOperationId, "FAIL-" + failedOperationId.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Extra op', ?, 'IN_HOUSE')",
                extraOpId, "EX-" + extraOpId.toString().substring(0, 6), sectionId);

        UUID staticParamId = UUID.randomUUID();
        UUID dynParamId = UUID.randomUUID();
        jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type, expected_numeric) "
                        + "VALUES (?, ?, 'Static dia', 'STATIC', 'NUMERIC', 10.0)",
                staticParamId, STATIC_CODE + "-" + staticParamId.toString().substring(0, 6));
        jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type) "
                        + "VALUES (?, ?, 'Dynamic dia', 'DYNAMIC', 'NUMERIC')",
                dynParamId, DYNAMIC_CODE + "-" + dynParamId.toString().substring(0, 6));
        jdbc.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (gen_random_uuid(), ?, ?, 1)",
                extraOpId, staticParamId);
        jdbc.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (gen_random_uuid(), ?, ?, 2)",
                extraOpId, dynParamId);

        UUID[] stepIds = new UUID[3];
        for (int i = 0; i < 3; i++) {
            stepIds[i] = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps "
                            + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                            + "VALUES (?, ?, ?, NULL, ?, 'OPERATION', ?)",
                    stepIds[i], scId, scProductId, i + 1, failedOperationId);
        }

        Fixture fixture = new Fixture(jdbc, tx, pmId, scId, scProductId,
                stepIds[0], stepIds[1], stepIds[2], extraOpId, staticParamId, dynParamId, null);
        PieceRef base = addPiece(fixture, 1, "DECIDED");
        return new Fixture(jdbc, tx, pmId, scId, scProductId,
                stepIds[0], stepIds[1], stepIds[2], extraOpId, staticParamId, dynParamId, base);
    }

    private static PieceRef addPiece(Fixture f, int serialNo, String exceptionStatus) {
        UUID pieceId = UUID.randomUUID();
        f.jdbc().update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                        + "VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED')",
                pieceId, f.scId(), f.scProductId(), serialNo,
                "SC/P/" + String.format("%03d", serialNo) + "-" + pieceId.toString().substring(0, 6));
        f.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                        + "VALUES (?, ?, ?, ?, 1, 'PASSED')",
                UUID.randomUUID(), f.scId(), pieceId, f.step1Id());
        UUID failedOpId = UUID.randomUUID();
        f.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                        + "VALUES (?, ?, ?, ?, 1, 'FAILED')",
                failedOpId, f.scId(), pieceId, f.step2Id());
        f.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                        + "VALUES (?, ?, ?, ?, 1, 'PENDING')",
                UUID.randomUUID(), f.scId(), pieceId, f.step3Id());

        UUID exceptionId = UUID.randomUUID();
        f.jdbc().update("INSERT INTO qc_exceptions "
                        + "(id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version) "
                        + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'out of spec', ?, 'PENDING', ?, 1)",
                exceptionId, f.scId(), pieceId, failedOpId, exceptionStatus, f.pmId());
        if ("DECIDED".equals(exceptionStatus)) {
            f.jdbc().update("INSERT INTO pm_dispositions "
                            + "(id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 'EXTRA_PROCESS', 'need extra process', ?)",
                    f.scId(), exceptionId, pieceId, failedOpId, f.pmId());
        }
        return new PieceRef(pieceId, failedOpId, exceptionId);
    }

    private static MasterOperationLookup lookupFor(JdbcTemplate jdbc, boolean withParameters) {
        return new MasterOperationLookup() {
            @Override
            public Optional<MasterOperationInfo> findOperation(UUID operationId) {
                List<MasterOperationInfo> rows = jdbc.query(
                        "SELECT id, kind, active FROM operations WHERE id = ?",
                        (rs, rowNum) -> new MasterOperationInfo(
                                rs.getObject("id", UUID.class),
                                rs.getString("kind"),
                                rs.getBoolean("active")),
                        operationId);
                return rows.stream().findFirst();
            }

            @Override
            public List<MasterParameterInfo> findOperationParameters(UUID operationId) {
                if (!withParameters) {
                    return List.of();
                }
                return jdbc.query(
                        "SELECT p.id, p.kind, p.data_type FROM operation_parameters op "
                                + "JOIN parameters p ON p.id = op.parameter_id "
                                + "WHERE op.operation_id = ? ORDER BY op.position",
                        (rs, rowNum) -> new MasterParameterInfo(
                                rs.getObject("id", UUID.class),
                                rs.getString("kind"),
                                rs.getString("data_type")),
                        operationId);
            }
        };
    }

    private static ExtraProcessExecutionService service(JdbcTemplate jdbc, boolean withParameters) {
        return new ExtraProcessExecutionService(
                new JdbcQcExceptionRepository(providerOf(jdbc)),
                new JdbcExceptionExecutionRepository(providerOf(jdbc)),
                lookupFor(jdbc, withParameters),
                null,
                null,
                AuditService.forJdbc(jdbc, MAPPER),
                MAPPER,
                Clock.systemUTC());
    }

    private static ExceptionExecutionCommand command(Fixture f, UUID exceptionId) {
        return new ExceptionExecutionCommand(
                exceptionId,
                ExecutionType.EXTRA_PROCESS,
                null,
                f.extraOpId(),
                "Weld and re-check",
                1L,
                List.of(new DynamicLimitInput(
                        f.dynParamId(), new BigDecimal("10.0000"), new BigDecimal("10.5000"), new BigDecimal("10.2000"))));
    }

    private static AuthenticatedUser pm(Fixture f) {
        return new AuthenticatedUser(f.pmId(), "pm", List.of("PM"), false);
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

    @Test
    void executeCreatesPieceScopedExtraStepReadyOperationAndExecutesException() throws Exception {
        runWithV035Schema("velan_p298_exe_ok", ds -> {
            Fixture f = createFixture(ds);

            ExceptionExecutionResult result = f.tx().execute(s -> service(f.jdbc(), true)
                    .execute(command(f, f.base().exceptionId()), "exe-ok", pm(f)));

            assertEquals(ExecutionType.EXTRA_PROCESS, result.executionType());
            assertNotNull(result.extraStepId());
            assertNotNull(result.createdPieceOperationId());
            assertEquals(ExecutionType.EXTRA_PROCESS, result.executionType());

            Map<String, Object> extraStep = f.jdbc().queryForMap(
                    "SELECT step_order, node_type, operation_id, is_extra_process, scoped_piece_id, source_exception_id "
                            + "FROM sc_product_template_steps WHERE id = ?",
                    result.extraStepId());
            assertEquals(2, ((Number) extraStep.get("step_order")).intValue(),
                    "Extra step shares the failed step order (Q29-1)");
            assertEquals("OPERATION", extraStep.get("node_type"));
            assertEquals(f.extraOpId(), extraStep.get("operation_id"));
            assertEquals(Boolean.TRUE, extraStep.get("is_extra_process"));
            assertEquals(f.base().pieceId(), extraStep.get("scoped_piece_id"));
            assertEquals(f.base().exceptionId(), extraStep.get("source_exception_id"));

            assertEquals("READY", f.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, result.createdPieceOperationId()));
            assertEquals(1, f.jdbc().queryForObject(
                    "SELECT attempt_no FROM piece_operations WHERE id = ?", Integer.class, result.createdPieceOperationId()));

            Map<String, Object> exception = f.jdbc().queryForMap(
                    "SELECT status, extra_step_id, executed_by, executed_at FROM qc_exceptions WHERE id = ?",
                    f.base().exceptionId());
            assertEquals("EXECUTED", exception.get("status"));
            assertEquals(result.extraStepId(), exception.get("extra_step_id"));
            assertEquals(f.pmId(), exception.get("executed_by"));
            assertNotNull(exception.get("executed_at"));

            assertEquals("IN_PRODUCTION_EXTRA_PROCESS", f.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, f.base().pieceId()));
            assertEquals(1, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_events WHERE piece_id = ? AND event_type = 'EXTRA_PROCESS_STARTED'",
                    Integer.class, f.base().pieceId()));
        });
    }

    @Test
    void executeCopiesStaticValuesAndPersistsDynamicLimits() throws Exception {
        runWithV035Schema("velan_p298_exe_params", ds -> {
            Fixture f = createFixture(ds);

            f.tx().executeWithoutResult(s -> service(f.jdbc(), true)
                    .execute(command(f, f.base().exceptionId()), "exe-params", pm(f)));

            UUID extraStepId = f.jdbc().queryForObject(
                    "SELECT extra_step_id FROM qc_exceptions WHERE id = ?", UUID.class, f.base().exceptionId());
            List<Map<String, Object>> params = f.jdbc().queryForList(
                    "SELECT sp.source_parameter_id, sp.code, sp.name, sp.kind, sp.data_type, sp.expected_numeric, "
                            + "sp.param_order, sp.sc_product_id, dv.min_value, dv.max_value, dv.target_value "
                            + "FROM sc_product_step_parameters sp "
                            + "LEFT JOIN sc_product_dynamic_values dv "
                            + "  ON dv.step_parameter_id = sp.id AND dv.sc_id = sp.sc_id "
                            + "WHERE sp.snapshot_step_id = ? ORDER BY sp.param_order",
                    extraStepId);
            assertEquals(2, params.size(), "One snapshot parameter per master operation parameter");

            Map<String, Object> staticRow = params.get(0);
            assertEquals(f.staticParamId(), staticRow.get("source_parameter_id"));
            assertEquals("STATIC", staticRow.get("kind"));
            assertEquals(0, new BigDecimal("10.0000").compareTo((BigDecimal) staticRow.get("expected_numeric")));
            assertEquals(1, ((Number) staticRow.get("param_order")).intValue());
            assertEquals(f.scProductId(), staticRow.get("sc_product_id"));

            Map<String, Object> dynamicRow = params.get(1);
            assertEquals(f.dynParamId(), dynamicRow.get("source_parameter_id"));
            assertEquals("DYNAMIC", dynamicRow.get("kind"));
            assertEquals(2, ((Number) dynamicRow.get("param_order")).intValue());
            assertEquals(0, new BigDecimal("10.0000").compareTo((BigDecimal) dynamicRow.get("min_value")));
            assertEquals(0, new BigDecimal("10.5000").compareTo((BigDecimal) dynamicRow.get("max_value")));
            assertEquals(0, new BigDecimal("10.2000").compareTo((BigDecimal) dynamicRow.get("target_value")));
        });
    }

    @Test
    void executeRejectsWrongExecutionTypeBeforeAnyWrite() throws Exception {
        runWithV035Schema("velan_p298_exe_type", ds -> {
            Fixture f = createFixture(ds);

            ExceptionExecutionCommand wrongType = new ExceptionExecutionCommand(
                    f.base().exceptionId(), ExecutionType.RETURN, f.step1Id(), null, null, 1L);

            assertThrows(ValidationException.class, () -> service(f.jdbc(), true)
                    .execute(wrongType, "exe-type", pm(f)));
            assertEquals(0, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
        });
    }

    @Test
    void executeRejectsOpenException() throws Exception {
        runWithV035Schema("velan_p298_exe_open", ds -> {
            Fixture f = createFixture(ds);
            PieceRef open = addPiece(f, 2, "OPEN");

            assertThrows(ConflictException.class, () -> service(f.jdbc(), true)
                    .execute(command(f, open.exceptionId()), "exe-open", pm(f)));
            assertEquals("OPEN", f.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, open.exceptionId()));
            assertEquals(0, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
        });
    }

    @Test
    void executeRejectsExtraOperationWithoutParameters() throws Exception {
        runWithV035Schema("velan_p298_exe_noparams", ds -> {
            Fixture f = createFixture(ds);

            assertThrows(ValidationException.class, () -> service(f.jdbc(), false)
                    .execute(command(f, f.base().exceptionId()), "exe-noparams", pm(f)));
            assertEquals(0, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
        });
    }

    @Test
    void executeRejectsMissingOrInvalidDynamicLimits() throws Exception {
        runWithV035Schema("velan_p298_exe_limits", ds -> {
            Fixture f = createFixture(ds);
            ExtraProcessExecutionService service = service(f.jdbc(), true);

            ExceptionExecutionCommand missing = new ExceptionExecutionCommand(
                    f.base().exceptionId(), ExecutionType.EXTRA_PROCESS, null, f.extraOpId(),
                    "Weld and re-check", 1L);
            assertThrows(ValidationException.class, () -> service.execute(missing, "exe-missing", pm(f)));

            ExceptionExecutionCommand inverted = new ExceptionExecutionCommand(
                    f.base().exceptionId(), ExecutionType.EXTRA_PROCESS, null, f.extraOpId(),
                    "Weld and re-check", 1L,
                    List.of(new DynamicLimitInput(
                            f.dynParamId(), new BigDecimal("11.0000"), new BigDecimal("10.0000"), new BigDecimal("10.2000"))));
            assertThrows(BusinessRuleException.class, () -> service.execute(inverted, "exe-inverted", pm(f)));

            ExceptionExecutionCommand targetOutside = new ExceptionExecutionCommand(
                    f.base().exceptionId(), ExecutionType.EXTRA_PROCESS, null, f.extraOpId(),
                    "Weld and re-check", 1L,
                    List.of(new DynamicLimitInput(
                            f.dynParamId(), new BigDecimal("10.0000"), new BigDecimal("10.5000"), new BigDecimal("11.0000"))));
            assertThrows(BusinessRuleException.class, () -> service.execute(targetOutside, "exe-target", pm(f)));

            assertEquals(0, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
        });
    }

    @Test
    void executeRejectsPieceThatIsNotOnHoldQcFailed() throws Exception {
        runWithV035Schema("velan_p298_exe_status", ds -> {
            Fixture f = createFixture(ds);
            PieceRef piece = addPiece(f, 2, "DECIDED");
            f.jdbc().update("UPDATE pieces SET status = 'IN_PRODUCTION' WHERE id = ?", piece.pieceId());

            assertThrows(ConflictException.class, () -> service(f.jdbc(), true)
                    .execute(command(f, piece.exceptionId()), "exe-status", pm(f)));
            assertEquals("IN_PRODUCTION", f.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, piece.pieceId()));
            assertEquals(0, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
        });
    }

    @Test
    void executeBulkRejectsDuplicateExceptionIds() throws Exception {
        runWithV035Schema("velan_p298_exe_dup", ds -> {
            Fixture f = createFixture(ds);
            ExceptionExecutionCommand cmd = command(f, f.base().exceptionId());

            assertThrows(ValidationException.class, () -> service(f.jdbc(), true)
                    .executeBulk(List.of(cmd, cmd), "exe-dup", pm(f)));
            assertEquals("DECIDED", f.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, f.base().exceptionId()));
        });
    }

    @Test
    void executeBulkRejectsMismatchedOperationAndLimits() throws Exception {
        runWithV035Schema("velan_p298_exe_mixed", ds -> {
            Fixture f = createFixture(ds);
            PieceRef second = addPiece(f, 2, "DECIDED");

            ExceptionExecutionCommand a = command(f, f.base().exceptionId());
            ExceptionExecutionCommand otherOperation = new ExceptionExecutionCommand(
                    second.exceptionId(), ExecutionType.EXTRA_PROCESS, null, UUID.randomUUID(),
                    "Weld and re-check", 1L, a.dynamicLimits());
            assertThrows(ValidationException.class, () -> service(f.jdbc(), true)
                    .executeBulk(List.of(a, otherOperation), "exe-other-op", pm(f)));

            ExceptionExecutionCommand otherLimits = new ExceptionExecutionCommand(
                    second.exceptionId(), ExecutionType.EXTRA_PROCESS, null, f.extraOpId(),
                    "Weld and re-check", 1L,
                    List.of(new DynamicLimitInput(
                            f.dynParamId(), new BigDecimal("10.1000"), new BigDecimal("10.6000"), new BigDecimal("10.3000"))));
            assertThrows(ValidationException.class, () -> service(f.jdbc(), true)
                    .executeBulk(List.of(a, otherLimits), "exe-other-limits", pm(f)));

            assertEquals("DECIDED", f.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, f.base().exceptionId()));
            assertEquals("DECIDED", f.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, second.exceptionId()));
        });
    }

    @Test
    void executeBulkRejectsMoreThan150() throws Exception {
        runWithV035Schema("velan_p298_exe_150", ds -> {
            Fixture f = createFixture(ds);
            List<ExceptionExecutionCommand> tooMany = new ArrayList<>(151);
            for (int i = 0; i < 151; i++) {
                tooMany.add(new ExceptionExecutionCommand(
                        UUID.randomUUID(), ExecutionType.EXTRA_PROCESS, null, f.extraOpId(),
                        "Weld and re-check", 1L,
                        List.of(new DynamicLimitInput(
                                f.dynParamId(), new BigDecimal("10.0000"), new BigDecimal("10.5000"), new BigDecimal("10.2000")))));
            }

            assertThrows(ValidationException.class, () -> service(f.jdbc(), true)
                    .executeBulk(tooMany, "exe-151", pm(f)));
            assertEquals(0, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
        });
    }

    @Test
    void executeBulkIsAllOrNothingWhenOneExceptionIsNotDecided() throws Exception {
        runWithV035Schema("velan_p298_exe_rollback", ds -> {
            Fixture f = createFixture(ds);
            PieceRef open = addPiece(f, 2, "OPEN");

            assertThrows(ConflictException.class, () -> service(f.jdbc(), true).executeBulk(
                    List.of(command(f, f.base().exceptionId()), command(f, open.exceptionId())),
                    "exe-rollback", pm(f)));

            assertEquals("DECIDED", f.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, f.base().exceptionId()));
            assertEquals("OPEN", f.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, open.exceptionId()));
            assertEquals(0, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
            assertEquals("ON_HOLD_QC_FAILED", f.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, f.base().pieceId()));
            assertEquals("ON_HOLD_QC_FAILED", f.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, open.pieceId()));
        });
    }

    @Test
    void executeBulkCreatesOneScopedStepAndReadyOperationPerPiece() throws Exception {
        runWithV035Schema("velan_p298_exe_bulk_ok", ds -> {
            Fixture f = createFixture(ds);
            PieceRef p2 = addPiece(f, 2, "DECIDED");
            PieceRef p3 = addPiece(f, 3, "DECIDED");
            AuthenticatedUser actor = pm(f);

            List<ExceptionExecutionResult> results = f.tx().execute(s -> service(f.jdbc(), true).executeBulk(
                    List.of(command(f, f.base().exceptionId()),
                            command(f, p2.exceptionId()),
                            command(f, p3.exceptionId())),
                    "exe-bulk-ok", actor));

            assertEquals(3, results.size());
            assertEquals(3, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
            assertEquals(3, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations po "
                            + "JOIN sc_product_template_steps s ON s.id = po.snapshot_step_id "
                            + "WHERE s.is_extra_process = TRUE AND po.status = 'READY' AND po.attempt_no = 1",
                    Integer.class));
            assertEquals(3, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM qc_exceptions WHERE status = 'EXECUTED' AND extra_step_id IS NOT NULL",
                    Integer.class));
            assertEquals(3, f.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM pieces WHERE status = 'IN_PRODUCTION_EXTRA_PROCESS'", Integer.class));
            assertEquals(3, results.stream().map(ExceptionExecutionResult::extraStepId).distinct().count());
        });
    }
}
