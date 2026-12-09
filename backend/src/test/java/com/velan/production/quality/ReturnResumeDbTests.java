package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import com.velan.production.quality.internal.application.ReturnExecutionService;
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

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class ReturnResumeDbTests {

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
            TransactionTemplate tx,
            QcExecutionService qcService,
            ReturnExecutionService returnService,
            UUID sectionId,
            UUID qcUserId,
            UUID pmUserId,
            UUID scId,
            UUID scProductId,
            UUID step1Id,
            UUID step2Id,
            UUID step3InHouseId,
            UUID step3VendorId,
            UUID paramId) {
    }

    private Harness setupHarness(DataSource ds, boolean nextIsVendor, boolean hasStep3) {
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
        ReturnExecutionService returnService = new ReturnExecutionService(
                execRepo, permService, idem, auditService, MAPPER, Clock.systemUTC());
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
        UUID prodId = UUID.randomUUID();
        UUID scProductId = UUID.randomUUID();
        UUID op1Id = UUID.randomUUID();
        UUID op2Id = UUID.randomUUID();
        UUID op3Id = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();
        UUID step3Id = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        UUID spParamId = UUID.randomUUID();

        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, ?)", sectionId, "SEC-" + sectionId.toString().substring(0, 6), "Section");
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'QC1', ?, 'h', ?, ?)",
                qcUserId, "qc." + qcUserId.toString().substring(0, 8), "EMP-QC-" + qcUserId.toString().substring(0, 6), DEPT_ID);
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM1', ?, 'h', ?, ?)",
                pmUserId, "pm." + pmUserId.toString().substring(0, 8), "EMP-PM-" + pmUserId.toString().substring(0, 6), DEPT_ID);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) SELECT gen_random_uuid(), ?, id FROM roles WHERE name = 'QC'", qcUserId);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) SELECT gen_random_uuid(), ?, id FROM roles WHERE name = 'PM'", pmUserId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (gen_random_uuid(), ?, ?)", qcUserId, sectionId);

        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op 1', ?, 'IN_HOUSE')",
                op1Id, "OP1-" + op1Id.toString().substring(0, 6), sectionId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op 2', ?, 'IN_HOUSE')",
                op2Id, "OP2-" + op2Id.toString().substring(0, 6), sectionId);
        if (hasStep3) {
            jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op 3', ?, ?)",
                    op3Id, "OP3-" + op3Id.toString().substring(0, 6), sectionId, nextIsVendor ? "VENDOR" : "IN_HOUSE");
        }

        jdbc.update("INSERT INTO parameters (id, code, name, kind, data_type) VALUES (?, ?, 'Dia', 'DYNAMIC', 'NUMERIC')",
                paramId, "PAR-" + paramId.toString().substring(0, 6));
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prodId, "Prod-" + prodId.toString().substring(0, 6));
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-" + scId.toString().substring(0, 6), pmUserId);
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 5)", scProductId, scId, prodId);

        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 1, 'OPERATION', ?)",
                step1Id, scId, scProductId, op1Id);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 2, 'OPERATION', ?)",
                step2Id, scId, scProductId, op2Id);
        if (hasStep3) {
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 3, 'OPERATION', ?)",
                    step3Id, scId, scProductId, op3Id);
        }

        for (UUID sId : hasStep3 ? List.of(step1Id, step2Id, step3Id) : List.of(step1Id, step2Id)) {
            UUID stepParamId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id, code, name, kind, data_type, param_order, is_optional) "
                            + "VALUES (?, ?, ?, ?, ?, 'P1', 'Dia', 'DYNAMIC', 'NUMERIC', 1, FALSE)",
                    stepParamId, scId, scProductId, sId, paramId);
            jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) "
                            + "VALUES (gen_random_uuid(), ?, ?, ?, ?, 10.0, 10.5, 10.2, ?)",
                    scId, scProductId, sId, stepParamId, pmUserId);
        }
        // Return the step2 param id for convenience (each step has its own sc_product_step_parameters row)
        spParamId = jdbc.queryForObject(
                "SELECT id FROM sc_product_step_parameters WHERE snapshot_step_id = ? LIMIT 1",
                UUID.class, step2Id);

        return new Harness(
                jdbc, tx, qcService, returnService, sectionId, qcUserId, pmUserId, scId, scProductId,
                step1Id, step2Id, nextIsVendor ? null : step3Id, nextIsVendor ? step3Id : null, spParamId);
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

    @Test
    void passOfFailedStepResumesToInProductionReadiesInHouseNextAndMarksEntryDone() throws Exception {
        runWithV035Schema("velan_296b_inhouse", ds -> {
            Harness h = setupHarness(ds, false, true);
            UUID pieceId = UUID.randomUUID();
            UUID siblingId = UUID.randomUUID();
            UUID failedOpId = UUID.randomUUID();
            UUID newStep2OpId = UUID.randomUUID();
            UUID step3OpId = UUID.randomUUID();
            UUID exId = UUID.randomUUID();

            h.jdbc().update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SC/P/001', 'IN_PRODUCTION_REWORK')",
                    pieceId, h.scId(), h.scProductId());
            h.jdbc().update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 2, 'SC/P/002', 'IN_PRODUCTION')",
                    siblingId, h.scId(), h.scProductId());
            h.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'SUPERSEDED')",
                    failedOpId, h.scId(), pieceId, h.step2Id());
            h.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 2, 'QC_PENDING')",
                    newStep2OpId, h.scId(), pieceId, h.step2Id());
            h.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PENDING')",
                    step3OpId, h.scId(), pieceId, h.step3InHouseId());
            h.jdbc().update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, target_snapshot_step_id, executed_by, executed_at) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'out of spec', 'EXECUTED', 'PENDING', ?, ?, ?, NOW())",
                    exId, h.scId(), pieceId, failedOpId, h.qcUserId(), h.step2Id(), h.pmUserId());
            h.jdbc().update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) VALUES (gen_random_uuid(), ?, ?, ?, ?, 'RETURN_TO_EARLIER_OPERATION', 'rework step 2', ?)",
                    h.scId(), exId, pieceId, failedOpId, h.pmUserId());

            AuthenticatedUser qc = new AuthenticatedUser(h.qcUserId(), "qc1", List.of("QC"), false);
            h.qcService().open(new OpenQcPieceOperationsRequest(h.scProductId(), h.step2Id(), List.of(newStep2OpId)), "k-open", qc);
            h.qcService().saveGrid(new SaveQcGridRequest(h.scProductId(), h.step2Id(), List.of(new SaveQcGridRequest.RowInput(newStep2OpId, 1L, List.of(new SaveQcGridRequest.CellInput(h.paramId(), DecimalNode.valueOf(new BigDecimal("10.2"))))))), qc);
            SubmitQcPieceOperationsResponse res = h.qcService().submit(
                    new SubmitQcPieceOperationsRequest(h.scProductId(), h.step2Id(), List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(newStep2OpId, 1L))), "k-sub", qc);

            assertEquals("IN_PRODUCTION", res.submittedPieces().get(0).pieceStatus());
            assertEquals(step3OpId, res.submittedPieces().get(0).nextReadyPieceOperationId());
            assertEquals("RESOLVED", h.jdbc().queryForObject("SELECT status FROM qc_exceptions WHERE id = ?", String.class, exId));
            assertEquals("READY", h.jdbc().queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, step3OpId));
            assertEquals("IN_PRODUCTION", h.jdbc().queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, siblingId));
        });
    }

    @Test
    void passWithVendorNextOrNoNextAndEarlierRewindStep() throws Exception {
        runWithV035Schema("velan_296b_variants", ds -> {
            Harness h = setupHarness(ds, true, true);
            UUID pVendor = UUID.randomUUID();
            UUID opVendorStep2 = UUID.randomUUID();
            UUID opVendorStep3 = UUID.randomUUID();
            UUID exVendor = UUID.randomUUID();

            h.jdbc().update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SC/P/001', 'IN_PRODUCTION_REWORK')",
                    pVendor, h.scId(), h.scProductId());
            UUID failedVendorOp = UUID.randomUUID();
            h.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'SUPERSEDED')",
                    failedVendorOp, h.scId(), pVendor, h.step2Id());
            h.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 2, 'QC_PENDING')",
                    opVendorStep2, h.scId(), pVendor, h.step2Id());
            h.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PENDING')",
                    opVendorStep3, h.scId(), pVendor, h.step3VendorId());
            h.jdbc().update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, target_snapshot_step_id, executed_by, executed_at) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'out', 'EXECUTED', 'PENDING', ?, ?, ?, NOW())",
                    exVendor, h.scId(), pVendor, failedVendorOp, h.qcUserId(), h.step2Id(), h.pmUserId());
            h.jdbc().update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) VALUES (gen_random_uuid(), ?, ?, ?, ?, 'RETURN_TO_EARLIER_OPERATION', 'rework', ?)",
                    h.scId(), exVendor, pVendor, failedVendorOp, h.pmUserId());

            AuthenticatedUser qc = new AuthenticatedUser(h.qcUserId(), "qc1", List.of("QC"), false);
            h.qcService().open(new OpenQcPieceOperationsRequest(h.scProductId(), h.step2Id(), List.of(opVendorStep2)), "kv-open", qc);
            h.qcService().saveGrid(new SaveQcGridRequest(h.scProductId(), h.step2Id(), List.of(new SaveQcGridRequest.RowInput(opVendorStep2, 1L, List.of(new SaveQcGridRequest.CellInput(h.paramId(), DecimalNode.valueOf(new BigDecimal("10.2"))))))), qc);
            SubmitQcPieceOperationsResponse res = h.qcService().submit(
                    new SubmitQcPieceOperationsRequest(h.scProductId(), h.step2Id(), List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(opVendorStep2, 1L))), "kv-sub", qc);

            assertEquals("IN_PRODUCTION", res.submittedPieces().get(0).pieceStatus());
            assertEquals("PENDING", h.jdbc().queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, opVendorStep3));
            assertEquals("RESOLVED", h.jdbc().queryForObject("SELECT status FROM qc_exceptions WHERE id = ?", String.class, exVendor));
        });
    }

    @Test
    void failOfFailedStepAndEarlierRewindStepCreatesNewOpenExceptionAttemptPlus1() throws Exception {
        runWithV035Schema("velan_296b_fail", ds -> {
            Harness h = setupHarness(ds, false, false);
            UUID p1 = UUID.randomUUID();
            UUID failedOp = UUID.randomUUID();
            UUID newOp = UUID.randomUUID();
            UUID exId = UUID.randomUUID();

            h.jdbc().update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SC/P/001', 'IN_PRODUCTION_REWORK')",
                    p1, h.scId(), h.scProductId());
            h.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'SUPERSEDED')",
                    failedOp, h.scId(), p1, h.step2Id());
            h.jdbc().update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 2, 'QC_PENDING')",
                    newOp, h.scId(), p1, h.step2Id());
            h.jdbc().update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, target_snapshot_step_id, executed_by, executed_at) "
                            + "VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'out', 'EXECUTED', 'PENDING', ?, ?, ?, NOW())",
                    exId, h.scId(), p1, failedOp, h.qcUserId(), h.step1Id(), h.pmUserId());
            h.jdbc().update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) VALUES (gen_random_uuid(), ?, ?, ?, ?, 'RETURN_TO_EARLIER_OPERATION', 'rework', ?)",
                    h.scId(), exId, p1, failedOp, h.pmUserId());

            AuthenticatedUser qc = new AuthenticatedUser(h.qcUserId(), "qc1", List.of("QC"), false);
            h.qcService().open(new OpenQcPieceOperationsRequest(h.scProductId(), h.step2Id(), List.of(newOp)), "kf-open", qc);
            h.qcService().saveGrid(new SaveQcGridRequest(h.scProductId(), h.step2Id(), List.of(new SaveQcGridRequest.RowInput(newOp, 1L, List.of(new SaveQcGridRequest.CellInput(h.paramId(), DecimalNode.valueOf(new BigDecimal("99.0"))))))), qc);
            SubmitQcPieceOperationsResponse res = h.qcService().submit(
                    new SubmitQcPieceOperationsRequest(h.scProductId(), h.step2Id(), List.of(new SubmitQcPieceOperationsRequest.SubmitRowRef(newOp, 1L))), "kf-sub", qc);

            assertEquals("ON_HOLD_QC_FAILED", res.submittedPieces().get(0).pieceStatus());
            assertEquals("RESOLVED", h.jdbc().queryForObject("SELECT status FROM qc_exceptions WHERE id = ?", String.class, exId));
            Integer openAttempt = h.jdbc().queryForObject(
                    "SELECT attempt_no FROM qc_exceptions WHERE piece_id = ? AND status = 'OPEN'", Integer.class, p1);
            assertNotNull(openAttempt);
            assertEquals(2, openAttempt);
            assertTrue(h.jdbc().queryForObject("SELECT COUNT(*) FROM qc_exceptions WHERE piece_id = ?", Integer.class, p1) == 2);
        });
    }
}
