package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsResponse;
import com.velan.production.quality.internal.application.QcExceptionService;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.domain.ExceptionExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExceptionRepository;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.FileService;
import com.velan.production.shared.storage.InMemoryFileStorage;
import com.velan.production.shared.storage.StorageProperties;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import tools.jackson.databind.node.DecimalNode;

/**
 * Phase 29.8 DB gate for the Phase 29.5 EXTRA_PROCESS QC resume path.
 *
 * Fixtures start after EXTRA_PROCESS execute (the execute path is covered by
 * ExtraProcessExecuteDbTests because it is currently blocked by a production
 * SQL/schema mismatch). PASS must resolve the failed operation to
 * RESOLVED_BY_EXTRA, move the exception EXECUTED -> RESOLVED, insert
 * EXTRA_PROCESS_RESOLVED and resume the piece. FAIL must resolve the previous
 * exception and create a new OPEN exception with attempt_no + 1 (Q29-11).
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ExtraProcessResumeDbTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record Harness(
            JdbcTemplate jdbc,
            QcExecutionService qcService,
            UUID sectionId,
            UUID qcUserId,
            UUID pmUserId,
            UUID scId,
            UUID scProductId,
            UUID step1Id,
            UUID failedStepId,
            UUID extraStepId,
            UUID nextStepId,
            UUID paramId) {
    }

    private Harness setupHarness(DataSource ds, String nextKind) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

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
        PermissionService permService = new PermissionService(permRepo);
        SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);
        AuditService auditService = AuditService.forJdbc(jdbc, MAPPER);
        IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
        FileService fileService = FileService.forJdbc(new InMemoryFileStorage(), providerOf(jdbc));
        StorageProperties storageProps = new StorageProperties("memory", 1024L * 1024L, Duration.ofMinutes(5), 20, null, null);
        DailyPriorityEntryCompletionPort dpPort = new DailyPriorityEntryCompletionService(
                new JdbcOperatorExecutionRepository(providerOf(jdbc)));
        StepTolerancesReadPort tolerancesPort = scProductId -> List.of();
        JdbcQcExceptionRepository qcExRepo = new JdbcQcExceptionRepository(providerOf(jdbc));
        QcExceptionService qcExceptionService = new QcExceptionService(
                qcExRepo, permService, idem, auditService, MAPPER, Clock.systemUTC());
        ExceptionExecutionRepository execRepo = new JdbcExceptionExecutionRepository(providerOf(jdbc));
        QcExecutionService qcService = new QcExecutionService(
                new JdbcQcExecutionRepository(providerOf(jdbc)),
                scopeResolver,
                idem,
                auditService,
                MAPPER,
                Clock.systemUTC(),
                tolerancesPort,
                new InMemoryFileStorage(),
                fileService,
                storageProps,
                tx,
                dpPort,
                qcExceptionService,
                execRepo);

        UUID sectionId = UUID.randomUUID();
        UUID qcUserId = UUID.randomUUID();
        UUID pmUserId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();

        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Extra resume section')",
                sectionId, "SEC-" + sectionId.toString().substring(0, 6));
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES (?, 'QC1', ?, 'h', ?, ?)",
                qcUserId, "qc." + qcUserId.toString().substring(0, 8), "EMP-QC-" + qcUserId.toString().substring(0, 6), DEPT_ID);
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES (?, 'PM1', ?, 'h', ?, ?)",
                pmUserId, "pm." + pmUserId.toString().substring(0, 8), "EMP-PM-" + pmUserId.toString().substring(0, 6), DEPT_ID);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) SELECT gen_random_uuid(), ?, id FROM roles WHERE code = 'QC'", qcUserId);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) SELECT gen_random_uuid(), ?, id FROM roles WHERE code = 'PM'", pmUserId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (gen_random_uuid(), ?, ?)", qcUserId, sectionId);

        UUID step1OpId = UUID.randomUUID();
        UUID extraOpId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Step 1', ?, 'IN_HOUSE')",
                step1OpId, "S1-" + step1OpId.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Extra QC', ?, 'QC')",
                extraOpId, "EXQ-" + extraOpId.toString().substring(0, 6), sectionId);

        UUID paramId = UUID.randomUUID();
        jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type) VALUES (?, ?, 'Dia', 'DYNAMIC', 'NUMERIC')",
                paramId, "PAR-" + paramId.toString().substring(0, 6));
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", productId, "Prod-" + productId.toString().substring(0, 6));
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-" + scId.toString().substring(0, 6), pmUserId);
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 5)",
                scProductId, scId, productId);

        UUID step1Id = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps "
                        + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                        + "VALUES (?, ?, ?, NULL, 1, 'OPERATION', ?)",
                step1Id, scId, scProductId, step1OpId);
        UUID failedStepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps "
                        + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                        + "VALUES (?, ?, ?, NULL, 2, 'OPERATION', ?)",
                failedStepId, scId, scProductId, step1OpId);

        UUID nextStepId = null;
        if (!"NONE".equals(nextKind)) {
            UUID nextOpId = UUID.randomUUID();
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Step 3', ?, ?)",
                    nextOpId, "S3-" + nextOpId.toString().substring(0, 6), sectionId, nextKind);
            nextStepId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps "
                            + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                            + "VALUES (?, ?, ?, NULL, 3, 'OPERATION', ?)",
                    nextStepId, scId, scProductId, nextOpId);
        }

        UUID pieceId = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                        + "VALUES (?, ?, ?, 1, 'SC/P/001', 'IN_PRODUCTION_EXTRA_PROCESS')",
                pieceId, scId, scProductId);
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                        + "VALUES (?, ?, ?, ?, 1, 'PASSED')",
                UUID.randomUUID(), scId, pieceId, step1Id);
        UUID failedOpId = UUID.randomUUID();
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                        + "VALUES (?, ?, ?, ?, 1, 'FAILED')",
                failedOpId, scId, pieceId, failedStepId);

        UUID extraStepId = UUID.randomUUID();
        UUID exceptionId = UUID.randomUUID();
        jdbc.update("INSERT INTO qc_exceptions "
                        + "(id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, "
                        + " raised_by, version, executed_by, executed_at, extra_step_id) "
                        + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'out of spec', 'EXECUTED', 'PENDING', ?, 1, ?, NOW(), ?)",
                exceptionId, scId, pieceId, failedOpId, qcUserId, pmUserId, extraStepId);
        jdbc.update("INSERT INTO sc_product_template_steps "
                        + "(id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id, "
                        + " is_extra_process, scoped_piece_id, source_exception_id) "
                        + "VALUES (?, ?, ?, NULL, 2, 'OPERATION', ?, TRUE, ?, ?)",
                extraStepId, scId, scProductId, extraOpId, pieceId, exceptionId);
        UUID extraOpRowId = UUID.randomUUID();
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                        + "VALUES (?, ?, ?, ?, 1, 'READY')",
                extraOpRowId, scId, pieceId, extraStepId);
        if (nextStepId != null) {
            jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES (?, ?, ?, ?, 1, 'PENDING')",
                    UUID.randomUUID(), scId, pieceId, nextStepId);
        }
        jdbc.update("INSERT INTO pm_dispositions "
                        + "(id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) "
                        + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 'EXTRA_PROCESS', 'extra process required', ?)",
                scId, exceptionId, pieceId, failedOpId, pmUserId);

        UUID stepParamId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_step_parameters "
                        + "(id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id, code, name, kind, data_type, "
                        + " param_order) "
                        + "VALUES (?, ?, ?, ?, ?, 'P1', 'Dia', 'DYNAMIC', 'NUMERIC', 1)",
                stepParamId, scId, scProductId, extraStepId, paramId);
        jdbc.update("INSERT INTO sc_product_dynamic_values "
                        + "(id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) "
                        + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 10.0, 10.5, 10.2, ?)",
                scId, scProductId, extraStepId, stepParamId, pmUserId);

        return new Harness(jdbc, qcService, sectionId, qcUserId, pmUserId, scId, scProductId,
                step1Id, failedStepId, extraStepId, nextStepId, stepParamId);
    }

    private void openSaveAndSubmit(
            Harness h,
            UUID extraOpId,
            BigDecimal measuredValue,
            String keyPrefix,
            SubmitQcPieceOperationsResponse[] responseHolder) {
        AuthenticatedUser qc = new AuthenticatedUser(h.qcUserId(), "qc1", List.of("QC"), false);
        h.qcService().open(new OpenQcPieceOperationsRequest(
                h.scProductId(), h.extraStepId(), List.of(extraOpId)), keyPrefix + "-open", qc);
        h.qcService().saveGrid(new SaveQcGridRequest(
                        h.scProductId(),
                        h.extraStepId(),
                        List.of(new SaveQcGridRequest.RowInput(
                                extraOpId,
                                currentVersion(h, extraOpId),
                                List.of(new SaveQcGridRequest.CellInput(
                                        h.paramId(), DecimalNode.valueOf(measuredValue)))))),
                qc);
        pause();
        responseHolder[0] = h.qcService().submit(
                new SubmitQcPieceOperationsRequest(
                        h.scProductId(),
                        h.extraStepId(),
                        List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(
                                extraOpId, currentVersion(h, extraOpId)))),
                keyPrefix + "-submit",
                qc);
    }

    private static long currentVersion(Harness h, UUID pieceOperationId) {
        Long version = h.jdbc().queryForObject(
                "SELECT version FROM piece_operations WHERE id = ?", Long.class, pieceOperationId);
        assertNotNull(version);
        return version;
    }

    private static void pause() {
        // no-op: keeps helper readable while allowing future retry hooks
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

    private static UUID extraOpRowId(Harness h) {
        return h.jdbc().queryForObject(
                "SELECT po.id FROM piece_operations po WHERE po.snapshot_step_id = ?",
                UUID.class, h.extraStepId());
    }

    private static UUID pieceId(Harness h) {
        return h.jdbc().queryForObject(
                "SELECT scoped_piece_id FROM sc_product_template_steps WHERE id = ?",
                UUID.class, h.extraStepId());
    }

    private static UUID exceptionId(Harness h) {
        return h.jdbc().queryForObject(
                "SELECT source_exception_id FROM sc_product_template_steps WHERE id = ?",
                UUID.class, h.extraStepId());
    }

    @Test
    void passWithNoNextStepResolvesExtraAndCompletesPiece() throws Exception {
        runWithV035Schema("velan_p298_exres_done", ds -> {
            Harness h = setupHarness(ds, "NONE");
            UUID pieceId = pieceId(h);
            UUID extraOp = extraOpRowId(h);
            UUID exId = exceptionId(h);

            SubmitQcPieceOperationsResponse[] holder = new SubmitQcPieceOperationsResponse[1];
            openSaveAndSubmit(h, extraOp, new BigDecimal("10.2"), "res-done", holder);

            assertEquals("COMPLETED", holder[0].submittedPieces().get(0).pieceStatus());
            assertEquals("RESOLVED", h.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, exId));
            assertEquals("RESOLVED_BY_EXTRA", h.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE snapshot_step_id = ? AND attempt_no = 1",
                    String.class, h.failedStepId()));
            assertEquals("PASSED", h.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, extraOp));
            assertEquals("COMPLETED", h.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, pieceId));
            assertEquals(1, h.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_events WHERE piece_id = ? AND event_type = 'EXTRA_PROCESS_RESOLVED'",
                    Integer.class, pieceId));
        });
    }

    @Test
    void passWithNextInHouseStepReadiesNextOperationAndResumesInProduction() throws Exception {
        runWithV035Schema("velan_p298_exres_inhouse", ds -> {
            Harness h = setupHarness(ds, "IN_HOUSE");
            UUID pieceId = pieceId(h);
            UUID extraOp = extraOpRowId(h);
            UUID exId = exceptionId(h);
            UUID nextOp = h.jdbc().queryForObject(
                    "SELECT id FROM piece_operations WHERE snapshot_step_id = ?", UUID.class, h.nextStepId());

            SubmitQcPieceOperationsResponse[] holder = new SubmitQcPieceOperationsResponse[1];
            openSaveAndSubmit(h, extraOp, new BigDecimal("10.2"), "res-inhouse", holder);

            assertEquals("IN_PRODUCTION", holder[0].submittedPieces().get(0).pieceStatus());
            assertEquals(nextOp, holder[0].submittedPieces().get(0).nextReadyPieceOperationId());
            assertEquals("READY", h.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, nextOp));
            assertEquals("RESOLVED", h.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, exId));
            assertEquals("IN_PRODUCTION", h.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, pieceId));
        });
    }

    @Test
    void passWithNextVendorStepLeavesItPendingAndResumesInProduction() throws Exception {
        runWithV035Schema("velan_p298_exres_vendor", ds -> {
            Harness h = setupHarness(ds, "VENDOR");
            UUID pieceId = pieceId(h);
            UUID extraOp = extraOpRowId(h);
            UUID nextOp = h.jdbc().queryForObject(
                    "SELECT id FROM piece_operations WHERE snapshot_step_id = ?", UUID.class, h.nextStepId());

            SubmitQcPieceOperationsResponse[] holder = new SubmitQcPieceOperationsResponse[1];
            openSaveAndSubmit(h, extraOp, new BigDecimal("10.2"), "res-vendor", holder);

            assertEquals("IN_PRODUCTION", holder[0].submittedPieces().get(0).pieceStatus());
            assertNull(holder[0].submittedPieces().get(0).nextReadyPieceOperationId());
            assertEquals("PENDING", h.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, nextOp));
            assertEquals("IN_PRODUCTION", h.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, pieceId));
        });
    }

    @Test
    void failResolvesPreviousExceptionAndCreatesOpenAttemptTwo() throws Exception {
        runWithV035Schema("velan_p298_exres_fail", ds -> {
            Harness h = setupHarness(ds, "NONE");
            UUID pieceId = pieceId(h);
            UUID extraOp = extraOpRowId(h);
            UUID exId = exceptionId(h);

            SubmitQcPieceOperationsResponse[] holder = new SubmitQcPieceOperationsResponse[1];
            openSaveAndSubmit(h, extraOp, new BigDecimal("99.0"), "res-fail", holder);

            assertEquals("ON_HOLD_QC_FAILED", holder[0].submittedPieces().get(0).pieceStatus());
            assertEquals("FAILED", h.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, extraOp));
            assertEquals("RESOLVED", h.jdbc().queryForObject(
                    "SELECT status FROM qc_exceptions WHERE id = ?", String.class, exId));
            assertEquals("ON_HOLD_QC_FAILED", h.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, pieceId));

            Integer openAttempt = h.jdbc().queryForObject(
                    "SELECT attempt_no FROM qc_exceptions WHERE piece_id = ? AND status = 'OPEN'",
                    Integer.class, pieceId);
            assertNotNull(openAttempt, "A new OPEN exception must be created for the failed extra operation");
            assertEquals(2, openAttempt, "Q29-11 requires the new exception attempt to be the previous attempt + 1");
            assertEquals(2, h.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM qc_exceptions WHERE piece_id = ?", Integer.class, pieceId));
            assertEquals(extraOp, h.jdbc().queryForObject(
                    "SELECT piece_operation_id FROM qc_exceptions WHERE piece_id = ? AND status = 'OPEN'",
                    UUID.class, pieceId));
        });
    }

    @Test
    void unrelatedPieceIsNotTouchedByExtraResume() throws Exception {
        runWithV035Schema("velan_p298_exres_sibling", ds -> {
            Harness h = setupHarness(ds, "NONE");
            UUID siblingId = UUID.randomUUID();
            h.jdbc().update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                            + "VALUES (?, ?, ?, 2, 'SC/P/002', 'IN_PRODUCTION')",
                    siblingId, h.scId(), h.scProductId());
            h.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES (?, ?, ?, ?, 1, 'PENDING')",
                    UUID.randomUUID(), h.scId(), siblingId, h.step1Id());

            UUID extraOp = extraOpRowId(h);
            SubmitQcPieceOperationsResponse[] holder = new SubmitQcPieceOperationsResponse[1];
            openSaveAndSubmit(h, extraOp, new BigDecimal("10.2"), "res-sibling", holder);

            assertEquals("IN_PRODUCTION", h.jdbc().queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, siblingId));
            assertEquals("PENDING", h.jdbc().queryForObject(
                    "SELECT status FROM piece_operations WHERE piece_id = ? AND snapshot_step_id = ? "
                            + "AND attempt_no = 1 AND status = 'PENDING'",
                    String.class, siblingId, h.step1Id()));
        });
    }
}
