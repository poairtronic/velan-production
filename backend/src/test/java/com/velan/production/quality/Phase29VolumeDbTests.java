package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.velan.production.quality.internal.application.ReturnExecutionService;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExceptionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 29.8 volume gate: set-based EXTRA_PROCESS and RETURN execution at 150
 * pieces must issue the same number of SQL statements as a 1-piece batch.
 *
 * Statement counts cover the repository + master-data lookup only; audit inserts
 * go through a separate, non-counting JdbcTemplate so the targets match the 29.7
 * limits (EXTRA_PROCESS <= 12, RETURN <= 7).
 *
 * Gated by REQUIRE_DB_TESTS=true and RUN_PHASE29_VOLUME=true; @Tag("volume") so
 * ordinary test runs never execute the 150-piece drills.
 */
@Tag("volume")
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
@EnabledIfEnvironmentVariable(named = "RUN_PHASE29_VOLUME", matches = "true")
class Phase29VolumeDbTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");
    private static final int BATCH = 150;

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record ExtraSeed(
            JdbcTemplate jdbc,
            UUID pmId,
            UUID scId,
            UUID scProductId,
            UUID step1Id,
            UUID step2Id,
            UUID extraOpId,
            UUID dynParamId,
            List<UUID> exceptionIds) {
    }

    private ExtraSeed seedExtra(DataSource ds, int pieceCount) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        UUID sectionId = UUID.randomUUID();
        UUID pmId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();

        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Volume section')",
                sectionId, "SEC-" + sectionId.toString().substring(0, 6));
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES (?, 'PM', ?, 'h', ?, ?)",
                pmId, "pm." + pmId.toString().substring(0, 8), "EMP-" + pmId.toString().substring(0, 8), DEPT_ID);
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", productId, "Prod-" + productId.toString().substring(0, 6));
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-" + scId.toString().substring(0, 8), pmId);
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProductId, scId, productId, pieceCount + 1);

        UUID failedOpId = UUID.randomUUID();
        UUID extraOpId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Body', ?, 'IN_HOUSE')",
                failedOpId, "BODY-" + failedOpId.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Extra', ?, 'IN_HOUSE')",
                extraOpId, "EXTRA-" + extraOpId.toString().substring(0, 6), sectionId);

        UUID staticParam = UUID.randomUUID();
        UUID dynParam = UUID.randomUUID();
        jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type, expected_numeric) "
                        + "VALUES (?, ?, 'Static', 'STATIC', 'NUMERIC', 10.0)",
                staticParam, "PS-" + staticParam.toString().substring(0, 6));
        jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type) VALUES (?, ?, 'Dyn', 'DYNAMIC', 'NUMERIC')",
                dynParam, "PD-" + dynParam.toString().substring(0, 6));
        jdbc.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (gen_random_uuid(), ?, ?, 1)",
                extraOpId, staticParam);
        jdbc.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (gen_random_uuid(), ?, ?, 2)",
                extraOpId, dynParam);

        UUID[] steps = new UUID[3];
        for (int i = 0; i < 3; i++) {
            steps[i] = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps "
                            + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                            + "VALUES (?, ?, ?, NULL, ?, 'OPERATION', ?)",
                    steps[i], scId, scProductId, i + 1, failedOpId);
        }

        List<UUID> exceptionIds = new ArrayList<>(pieceCount);
        for (int i = 1; i <= pieceCount; i++) {
            UUID pieceId = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                            + "VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED')",
                    pieceId, scId, scProductId, i, "VOL/P/" + String.format("%03d", i));
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES (?, ?, ?, ?, 1, 'PASSED')",
                    UUID.randomUUID(), scId, pieceId, steps[0]);
            UUID failedOp = UUID.randomUUID();
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES (?, ?, ?, ?, 1, 'FAILED')",
                    failedOp, scId, pieceId, steps[1]);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES (?, ?, ?, ?, 1, 'PENDING')",
                    UUID.randomUUID(), scId, pieceId, steps[2]);
            UUID exId = UUID.randomUUID();
            jdbc.update("INSERT INTO qc_exceptions "
                            + "(id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'volume', 'DECIDED', 'PENDING', ?, 1)",
                    exId, scId, pieceId, failedOp, pmId);
            jdbc.update("INSERT INTO pm_dispositions "
                            + "(id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 'EXTRA_PROCESS', 'volume extra', ?)",
                    scId, exId, pieceId, failedOp, pmId);
            exceptionIds.add(exId);
        }

        return new ExtraSeed(jdbc, pmId, scId, scProductId, steps[0], steps[1], extraOpId, dynParam, exceptionIds);
    }

    private record ReturnSeed(
            JdbcTemplate jdbc,
            UUID pmId,
            UUID scId,
            UUID scProductId,
            UUID step1Id,
            List<UUID> exceptionIds) {
    }

    private ReturnSeed seedReturn(DataSource ds, int pieceCount) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        UUID sectionId = UUID.randomUUID();
        UUID pmId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();

        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Return volume')",
                sectionId, "SEC-" + sectionId.toString().substring(0, 6));
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES (?, 'PM', ?, 'h', ?, ?)",
                pmId, "pm." + pmId.toString().substring(0, 8), "EMP-" + pmId.toString().substring(0, 8), DEPT_ID);
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", productId, "Prod-" + productId.toString().substring(0, 6));
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-" + scId.toString().substring(0, 8), pmId);
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                scProductId, scId, productId, pieceCount);

        UUID[] operations = new UUID[3];
        UUID[] steps = new UUID[3];
        for (int i = 0; i < 3; i++) {
            operations[i] = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, ?, ?, 'IN_HOUSE')",
                    operations[i], "ROP" + i + "-" + operations[i].toString().substring(0, 6),
                    "Return op " + i, sectionId);
            steps[i] = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps "
                            + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                            + "VALUES (?, ?, ?, NULL, ?, 'OPERATION', ?)",
                    steps[i], scId, scProductId, i + 1, operations[i]);
        }

        List<UUID> exceptionIds = new ArrayList<>(pieceCount);
        for (int i = 1; i <= pieceCount; i++) {
            UUID pieceId = UUID.randomUUID();
            jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                            + "VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED')",
                    pieceId, scId, scProductId, i, "RET/P/" + String.format("%03d", i));
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES (?, ?, ?, ?, 1, 'PASSED')",
                    UUID.randomUUID(), scId, pieceId, steps[0]);
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES (?, ?, ?, ?, 1, 'PASSED')",
                    UUID.randomUUID(), scId, pieceId, steps[1]);
            UUID failedOp = UUID.randomUUID();
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES (?, ?, ?, ?, 1, 'FAILED')",
                    failedOp, scId, pieceId, steps[2]);
            UUID exId = UUID.randomUUID();
            jdbc.update("INSERT INTO qc_exceptions "
                            + "(id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'volume', 'DECIDED', 'PENDING', ?, 1)",
                    exId, scId, pieceId, failedOp, pmId);
            jdbc.update("INSERT INTO pm_dispositions "
                            + "(id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 'RETURN_TO_EARLIER_OPERATION', 'volume return', ?)",
                    scId, exId, pieceId, failedOp, pmId);
            exceptionIds.add(exId);
        }

        return new ReturnSeed(jdbc, pmId, scId, scProductId, steps[0], exceptionIds);
    }

    private static MasterOperationLookup lookupFor(JdbcTemplate jdbc) {
        return new MasterOperationLookup() {
            @Override
            public Optional<MasterOperationInfo> findOperation(UUID operationId) {
                List<MasterOperationInfo> rows = jdbc.query(
                        "SELECT id, kind, active FROM operations WHERE id = ?",
                        (rs, rowNum) -> new MasterOperationInfo(
                                rs.getObject("id", UUID.class), rs.getString("kind"), rs.getBoolean("active")),
                        operationId);
                return rows.stream().findFirst();
            }

            @Override
            public List<MasterParameterInfo> findOperationParameters(UUID operationId) {
                return jdbc.query(
                        "SELECT p.id, p.kind, p.data_type FROM operation_parameters op "
                                + "JOIN parameters p ON p.id = op.parameter_id "
                                + "WHERE op.operation_id = ? ORDER BY op.position",
                        (rs, rowNum) -> new MasterParameterInfo(
                                rs.getObject("id", UUID.class), rs.getString("kind"), rs.getString("data_type")),
                        operationId);
            }
        };
    }

    private void runWithV035Schema(String prefix, DatabaseTestSupport.SchemaAction testBody) throws Exception {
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
            try (Statement st = conn.createStatement()) {
                st.execute("SET search_path TO " + schema);
            }
            testBody.execute(conn, schema);
        });
    }

    private static DataSource wrapCountingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && result instanceof Connection conn) {
                        return wrapCountingConnection(conn, counter);
                    }
                    return result;
                });
    }

    private static Connection wrapCountingConnection(Connection delegate, AtomicInteger counter) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("prepareStatement".equals(name) || "createStatement".equals(name)) {
                        counter.incrementAndGet();
                    }
                    return method.invoke(delegate, args);
                });
    }

    @Test
    void extraProcessBulk150UsesSameStatementCountAsOne() throws Exception {
        runWithV035Schema("velan_p298_vol_extra", (conn, schema) -> {
            DataSource raw = new SingleConnectionDataSource(conn, true);
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource counting = wrapCountingDataSource(raw, sqlCount);
            JdbcTemplate fixtureJdbc = new JdbcTemplate(raw);
            JdbcTemplate countJdbc = new JdbcTemplate(counting);

            ExtraSeed seed = seedExtra(raw, BATCH + 1);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(counting));
            AuditService audit = AuditService.forJdbc(fixtureJdbc, MAPPER);
            ExtraProcessExecutionService service = new ExtraProcessExecutionService(
                    new JdbcQcExceptionRepository(providerOf(countJdbc)),
                    new JdbcExceptionExecutionRepository(providerOf(countJdbc)),
                    lookupFor(countJdbc),
                    null,
                    null,
                    audit,
                    MAPPER,
                    Clock.systemUTC());
            AuthenticatedUser actor = new AuthenticatedUser(seed.pmId(), "pm", List.of("PM"), false);
            List<DynamicLimitInput> limits = List.of(new DynamicLimitInput(
                    seed.dynParamId(), new BigDecimal("10.0000"), new BigDecimal("10.5000"), new BigDecimal("10.2000")));

            ExceptionExecutionCommand first = new ExceptionExecutionCommand(
                    seed.exceptionIds().get(0), ExecutionType.EXTRA_PROCESS, null, seed.extraOpId(),
                    "volume", 1L, limits);
            sqlCount.set(0);
            long startOne = System.nanoTime();
            List<ExceptionExecutionResult> one = tx.execute(s -> service.executeBulk(List.of(first), "vol-extra-1", actor));
            long elapsedOne = System.nanoTime() - startOne;
            int countOne = sqlCount.get();
            assertEquals(1, one.size());

            List<ExceptionExecutionCommand> many = new ArrayList<>(BATCH);
            for (int i = 1; i <= BATCH; i++) {
                many.add(new ExceptionExecutionCommand(
                        seed.exceptionIds().get(i), ExecutionType.EXTRA_PROCESS, null, seed.extraOpId(),
                        "volume", 1L, limits));
            }
            sqlCount.set(0);
            long startMany = System.nanoTime();
            List<ExceptionExecutionResult> bulk = tx.execute(s -> service.executeBulk(many, "vol-extra-150", actor));
            long elapsedMany = System.nanoTime() - startMany;
            int countMany = sqlCount.get();

            System.out.printf("EXTRA_PROCESS volume: 1 piece=%d SQL/%d ms, %d pieces=%d SQL/%d ms%n",
                    countOne, elapsedOne / 1_000_000, BATCH, countMany, elapsedMany / 1_000_000);
            assertEquals(BATCH, bulk.size());
            assertEquals(countOne, countMany, "Set-based EXTRA_PROCESS must not scale SQL statements with batch size");
            assertTrue(countOne <= 12, "EXTRA_PROCESS 150-piece target is <= 12 SQL statements, was " + countOne);
            assertEquals(BATCH + 1, fixtureJdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
        });
    }

    @Test
    void returnBulk150UsesSameStatementCountAsOne() throws Exception {
        runWithV035Schema("velan_p298_vol_return", (conn, schema) -> {
            DataSource raw = new SingleConnectionDataSource(conn, true);
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource counting = wrapCountingDataSource(raw, sqlCount);
            JdbcTemplate fixtureJdbc = new JdbcTemplate(raw);
            JdbcTemplate countJdbc = new JdbcTemplate(counting);

            ReturnSeed seed = seedReturn(raw, BATCH + 1);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(counting));
            AuditService audit = AuditService.forJdbc(fixtureJdbc, MAPPER);
            ReturnExecutionService service = new ReturnExecutionService(
                    new JdbcExceptionExecutionRepository(providerOf(countJdbc)),
                    null,
                    null,
                    audit,
                    MAPPER,
                    Clock.systemUTC());
            AuthenticatedUser actor = new AuthenticatedUser(seed.pmId(), "pm", List.of("PM"), false);

            ExceptionExecutionCommand first = new ExceptionExecutionCommand(
                    seed.exceptionIds().get(0), ExecutionType.RETURN, seed.step1Id(), null, null, 1L);
            sqlCount.set(0);
            long startOne = System.nanoTime();
            List<ExceptionExecutionResult> one = tx.execute(s -> service.executeBulk(List.of(first), "vol-return-1", actor));
            long elapsedOne = System.nanoTime() - startOne;
            int countOne = sqlCount.get();
            assertEquals(1, one.size());

            List<ExceptionExecutionCommand> many = new ArrayList<>(BATCH);
            for (int i = 1; i <= BATCH; i++) {
                many.add(new ExceptionExecutionCommand(
                        seed.exceptionIds().get(i), ExecutionType.RETURN, seed.step1Id(), null, null, 1L));
            }
            sqlCount.set(0);
            long startMany = System.nanoTime();
            List<ExceptionExecutionResult> bulk = tx.execute(s -> service.executeBulk(many, "vol-return-150", actor));
            long elapsedMany = System.nanoTime() - startMany;
            int countMany = sqlCount.get();

            System.out.printf("RETURN volume: 1 piece=%d SQL/%d ms, %d pieces=%d SQL/%d ms%n",
                    countOne, elapsedOne / 1_000_000, BATCH, countMany, elapsedMany / 1_000_000);
            assertEquals(BATCH, bulk.size());
            assertEquals(countOne, countMany, "Set-based RETURN must not scale SQL statements with batch size");
            assertTrue(countOne <= 7, "RETURN 150-piece target is <= 7 SQL statements, was " + countOne);
            assertEquals(BATCH + 1, fixtureJdbc.queryForObject(
                    "SELECT COUNT(*) FROM qc_exceptions WHERE status = 'EXECUTED' AND target_snapshot_step_id IS NOT NULL",
                    Integer.class));
        });
    }

    @Test
    void extraBulk150RollsBackWhenOneVersionIsStale() throws Exception {
        runWithV035Schema("velan_p298_vol_rb", (conn, schema) -> {
            DataSource raw = new SingleConnectionDataSource(conn, true);
            JdbcTemplate jdbc = new JdbcTemplate(raw);
            ExtraSeed seed = seedExtra(raw, BATCH);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(raw));
            ExtraProcessExecutionService service = new ExtraProcessExecutionService(
                    new JdbcQcExceptionRepository(providerOf(jdbc)),
                    new JdbcExceptionExecutionRepository(providerOf(jdbc)),
                    lookupFor(jdbc),
                    null,
                    null,
                    AuditService.forJdbc(jdbc, MAPPER),
                    MAPPER,
                    Clock.systemUTC());
            AuthenticatedUser actor = new AuthenticatedUser(seed.pmId(), "pm", List.of("PM"), false);
            List<DynamicLimitInput> limits = List.of(new DynamicLimitInput(
                    seed.dynParamId(), new BigDecimal("10.0000"), new BigDecimal("10.5000"), new BigDecimal("10.2000")));

            List<ExceptionExecutionCommand> commands = new ArrayList<>(BATCH);
            for (int i = 0; i < BATCH; i++) {
                commands.add(new ExceptionExecutionCommand(
                        seed.exceptionIds().get(i),
                        ExecutionType.EXTRA_PROCESS,
                        null,
                        seed.extraOpId(),
                        "volume",
                        i == BATCH - 1 ? 99L : 1L,
                        limits));
            }

            assertThrows(ConflictException.class, () -> tx.executeWithoutResult(
                    s -> service.executeBulk(commands, "vol-extra-rollback", actor)));

            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE is_extra_process = TRUE", Integer.class));
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM qc_exceptions WHERE status = 'EXECUTED'", Integer.class));
            assertEquals(BATCH, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pieces WHERE status = 'ON_HOLD_QC_FAILED'", Integer.class));
        });
    }
}
