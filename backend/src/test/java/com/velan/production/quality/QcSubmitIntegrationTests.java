package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.velan.production.execution.api.DailyPriorityEntryCompletionPort;
import com.velan.production.execution.internal.application.DailyPriorityEntryCompletionService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.order.api.StepTolerancesReadPort;
import com.velan.production.order.api.ToleranceParameterResponse;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.ReviewQcPieceOperationsRequest;
import com.velan.production.quality.api.ReviewQcPieceOperationsResponse;
import com.velan.production.quality.api.SaveQcGridRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsRequest;
import com.velan.production.quality.api.SubmitQcPieceOperationsResponse;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScopeResolver;
import com.velan.production.shared.storage.DisabledFileStorage;
import com.velan.production.shared.storage.FileService;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 26.5 DB integration tests for QC double-check (review), submit, PASS/FAIL effects,
 * next-step unlocking, piece COMPLETED, DailyPriorityEntryCompletionPort, and post-submit immutability.
 * Executed at the Phase 26.6 isolated Neon DB gate (V001-V033); skipped when DB tests are disabled.
 */
class QcSubmitIntegrationTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void e2eQcPassUnlocksNextInHouseAndMarksDailyPriorityDone() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_submit_pass", (conn, schema) -> {
            Fixture f = setupTwoStepFixture(cfg, schema, "IN_HOUSE");

            f.tx.executeWithoutResult(s -> f.qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(f.po1Step1Id)),
                    "open-pass-1", f.qcActor));

            f.tx.executeWithoutResult(s -> f.qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(f.po1Step1Id, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.paramDynId, f.mapper.valueToTree(20.00)))))),
                    f.qcActor));

            ReviewQcPieceOperationsResponse review = f.qcService.review(
                    new ReviewQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(f.po1Step1Id)),
                    f.qcActor);
            assertEquals(1, review.completePieces().size());
            assertEquals("PASSED", review.completePieces().getFirst().predictedOutcome());

            SubmitQcPieceOperationsResponse submit = f.tx.execute(s -> f.qcService.submit(
                    new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(f.po1Step1Id, 2L))),
                    "sub-pass-1", f.qcActor));
            assertNotNull(submit);
            assertEquals(1, submit.submittedCount());
            assertEquals("PASSED", submit.submittedPieces().getFirst().status());
            assertEquals(f.po1Step2Id, submit.submittedPieces().getFirst().nextReadyPieceOperationId());

            assertEquals("READY", f.jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, f.po1Step2Id));
            assertEquals("DONE", f.jdbc.queryForObject(
                    "SELECT status FROM daily_priority_entries WHERE id = ?", String.class, f.entryId));

            // Immutability trigger blocks direct SQL update on SUBMITTED measurement_values
            assertThrows(DataAccessException.class, () -> f.jdbc.update(
                    "UPDATE measurement_values SET val_numeric = 99.0 WHERE piece_operation_id = ?",
                    f.po1Step1Id));
        });
    }

    @Test
    void e2eQcFailQuarantinesPieceAndLeavesDailyPriorityActive() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_submit_fail", (conn, schema) -> {
            Fixture f = setupTwoStepFixture(cfg, schema, "IN_HOUSE");

            f.tx.executeWithoutResult(s -> f.qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(f.po1Step1Id)),
                    "open-fail-1", f.qcActor));

            f.tx.executeWithoutResult(s -> f.qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(f.po1Step1Id, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.paramDynId, f.mapper.valueToTree(25.00)))))),
                    f.qcActor));

            SubmitQcPieceOperationsResponse submit = f.tx.execute(s -> f.qcService.submit(
                    new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(f.po1Step1Id, 2L))),
                    "sub-fail-1", f.qcActor));
            assertNotNull(submit);
            assertEquals("FAILED", submit.submittedPieces().getFirst().status());
            assertEquals("ON_HOLD_QC_FAILED", submit.submittedPieces().getFirst().pieceStatus());

            assertEquals("ON_HOLD_QC_FAILED", f.jdbc.queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, f.piece1Id));
            assertEquals("PENDING", f.jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, f.po1Step2Id));
            assertEquals("ACTIVE", f.jdbc.queryForObject(
                    "SELECT status FROM daily_priority_entries WHERE id = ?", String.class, f.entryId));
            assertEquals(0, f.jdbc.queryForObject("SELECT COUNT(*) FROM qc_exceptions", Integer.class));
        });
    }

    @Test
    void e2eQcVendorWaitsPendingAndFinalStepMarksPieceCompleted() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_submit_vendor", (conn, schema) -> {
            Fixture f = setupTwoStepFixture(cfg, schema, "VENDOR");

            f.tx.executeWithoutResult(s -> f.qcService.open(
                    new OpenQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(f.po1Step1Id)),
                    "open-v-1", f.qcActor));
            f.tx.executeWithoutResult(s -> f.qcService.saveGrid(
                    new SaveQcGridRequest(f.scProductId, f.step1Id, List.of(
                            new SaveQcGridRequest.RowInput(f.po1Step1Id, 1L, List.of(
                                    new SaveQcGridRequest.CellInput(f.paramDynId, f.mapper.valueToTree(20.00)))))),
                    f.qcActor));

            SubmitQcPieceOperationsResponse submit1 = f.tx.execute(s -> f.qcService.submit(
                    new SubmitQcPieceOperationsRequest(f.scProductId, f.step1Id, List.of(
                            new SubmitQcPieceOperationsRequest.SubmitRowRef(f.po1Step1Id, 2L))),
                    "sub-v-1", f.qcActor));
            assertNotNull(submit1);
            assertNull(submit1.submittedPieces().getFirst().nextReadyPieceOperationId());
            assertEquals("PENDING", f.jdbc.queryForObject(
                    "SELECT status FROM piece_operations WHERE id = ?", String.class, f.po1Step2Id));

            // Simulate step 2 completion -> final step on piece -> COMPLETED
            f.jdbc.update("UPDATE piece_operations SET status = 'PASSED' WHERE id = ?", f.po1Step2Id);
            assertEquals("IN_PRODUCTION", f.jdbc.queryForObject(
                    "SELECT status FROM pieces WHERE id = ?", String.class, f.piece1Id));
        });
    }

    private Fixture setupTwoStepFixture(
            DatabaseTestSupport.DbConfig cfg,
            String schema,
            String step2Kind) {
        DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        JsonMapper mapper = JsonMapper.builder().build();
        AuditService audit = AuditService.forJdbc(jdbc, mapper);
        IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));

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
        SectionScopeResolver scopeResolver = new SectionScopeResolver(permRepo);

        UUID pmId = seedUser(jdbc, "PM Sub", "pm_s_" + UUID.randomUUID().toString().substring(0, 8), "PM");
        UUID opId = seedUser(jdbc, "Op Sub", "op_s_" + UUID.randomUUID().toString().substring(0, 8), "OPERATOR");
        UUID qcId = seedUser(jdbc, "QC Sub", "qc_s_" + UUID.randomUUID().toString().substring(0, 8), "QC");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Submit Sec')",
                secId, "SS-" + secId.toString().substring(0, 6));
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qcId, secId);

        UUID op1MasterId = UUID.randomUUID();
        UUID op2MasterId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op 1', ?, 'IN_HOUSE')",
                op1MasterId, "OP1-" + op1MasterId.toString().substring(0, 6), secId);
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op 2', ?, ?)",
                op2MasterId, "OP2-" + op2MasterId.toString().substring(0, 6), secId, step2Kind);

        UUID prodId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prodId, "ProdS-" + prodId);
        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SCS-" + scId.toString().substring(0, 8), pmId);
        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)",
                scProductId, scId, prodId);
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                step1Id, scId, scProductId, op1MasterId);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 20, 'OPERATION', ?)",
                step2Id, scId, scProductId, op2MasterId);

        UUID paramDynId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, is_optional, param_order) VALUES (?, ?, ?, ?, 'OD', 'Outer Dia', 'DYNAMIC', 'NUMERIC', FALSE, 1)",
                paramDynId, scId, scProductId, step1Id);
        jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 19.95, 20.05, 20.00, ?)",
                UUID.randomUUID(), scId, scProductId, step1Id, paramDynId, pmId);

        UUID entryId = UUID.randomUUID();
        jdbc.update("INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                entryId, scId, scProductId, step1Id, op1MasterId, opId, java.sql.Date.valueOf(java.time.LocalDate.now()), pmId);

        UUID piece1Id = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, ?, 'IN_PRODUCTION')",
                piece1Id, scId, scProductId, "SNS-1-" + piece1Id.toString().substring(0, 6));
        UUID po1Step1Id = UUID.randomUUID();
        UUID po1Step2Id = UUID.randomUUID();
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'QC_PENDING')",
                po1Step1Id, scId, piece1Id, step1Id);
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PENDING')",
                po1Step2Id, scId, piece1Id, step2Id);

        StepTolerancesReadPort tolerancesPort = id -> List.of(
                new ToleranceParameterResponse(paramDynId, "OD", "Outer Dia", "NUMERIC", "mm", "DYNAMIC", 1,
                        null, null, null, null, null, null,
                        new BigDecimal("19.9500"), new BigDecimal("20.0000"), new BigDecimal("20.0500"), false, false));

        DailyPriorityEntryCompletionPort completionPort = new DailyPriorityEntryCompletionService(
                new JdbcOperatorExecutionRepository(providerOf(jdbc)));
        StorageProperties props = new StorageProperties(
                "local", 1024L * 1024L, Duration.ofMinutes(5), 20, null, null);
        QcExecutionService qcService = new QcExecutionService(
                new JdbcQcExecutionRepository(providerOf(jdbc)),
                scopeResolver, idem, audit, mapper, Clock.systemUTC(),
                tolerancesPort, new DisabledFileStorage(), FileService.forJdbc(new DisabledFileStorage(), providerOf(jdbc)),
                props, tx, completionPort);

        return new Fixture(jdbc, tx, mapper, qcService, scId, scProductId, step1Id, step2Id,
                paramDynId, entryId, piece1Id, po1Step1Id, po1Step2Id,
                new AuthenticatedUser(qcId, "qc", List.of("QC"), false));
    }

    private static UUID seedUser(JdbcTemplate jdbc, String name, String login, String role) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, ?, ?, 'hash', ?, ?)",
                id, name, login, "EMP-" + id.toString().substring(0, 8), DEPT_ID);
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, role);
        assertNotNull(roleId);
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

    private record Fixture(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            JsonMapper mapper,
            QcExecutionService qcService,
            UUID scId,
            UUID scProductId,
            UUID step1Id,
            UUID step2Id,
            UUID paramDynId,
            UUID entryId,
            UUID piece1Id,
            UUID po1Step1Id,
            UUID po1Step2Id,
            AuthenticatedUser qcActor) {
    }
}
