package com.velan.production.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.api.OpenPieceOperationsRequest;
import com.velan.production.execution.api.ReviewPieceOperationsResponse;
import com.velan.production.execution.api.SaveOperatorGridRequest;
import com.velan.production.execution.api.SubmitPieceOperationsRequest;
import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.quality.api.OpenQcPieceOperationsRequest;
import com.velan.production.quality.api.OpenQcPieceOperationsResponse;
import com.velan.production.quality.internal.application.QcExecutionService;
import com.velan.production.quality.internal.infrastructure.JdbcQcExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.PermissionRepository;
import com.velan.production.shared.security.SectionScopeResolver;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 26.3 DB concurrency/race integration tests for QC open.
 * Executed at the Phase 26.6 isolated Neon DB gate (V001-V033); skipped when DB tests are disabled.
 */
class QcOpenRaceIntegrationTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @Test
    void twoQcUsersOpeningSamePiece_exactlyOneWinsAndOtherGets409() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_race_qc", (conn, schema) -> {
            Fixture f = setupFixture(cfg, schema, "QC_PENDING");

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<Object> r1 = pool.submit(raceCall(ready, go, () -> f.tx.execute(s ->
                        f.qcService.open(
                                new OpenQcPieceOperationsRequest(f.scProductId, f.stepId, List.of(f.poId)),
                                "race-qc-1",
                                f.qc1Actor))));
                Future<Object> r2 = pool.submit(raceCall(ready, go, () -> f.tx.execute(s ->
                        f.qcService.open(
                                new OpenQcPieceOperationsRequest(f.scProductId, f.stepId, List.of(f.poId)),
                                "race-qc-2",
                                f.qc2Actor))));

                assertTrue(ready.await(10, TimeUnit.SECONDS));
                go.countDown();

                Object o1 = r1.get(30, TimeUnit.SECONDS);
                Object o2 = r2.get(30, TimeUnit.SECONDS);

                int successes = (o1 instanceof OpenQcPieceOperationsResponse ? 1 : 0)
                        + (o2 instanceof OpenQcPieceOperationsResponse ? 1 : 0);
                int conflicts = (o1 instanceof ConflictException ? 1 : 0)
                        + (o2 instanceof ConflictException ? 1 : 0);
                assertEquals(1, successes, "Expected exactly 1 QC user to win: " + o1 + " / " + o2);
                assertEquals(1, conflicts, "Expected other QC user to receive 409 Conflict: " + o1 + " / " + o2);

                assertEquals("QC_IN_PROGRESS", f.jdbc.queryForObject(
                        "SELECT status FROM piece_operations WHERE id = ?", String.class, f.poId));
                assertEquals(1, f.jdbc.queryForObject(
                        "SELECT COUNT(*) FROM qc_inspections WHERE piece_operation_id = ? AND decision = 'CLAIMED_IN_PROGRESS'",
                        Integer.class, f.poId));
            }
        });
    }

    @Test
    void qcOpenVsOperatorSubmit_consistentTransition() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_race_submit", (conn, schema) -> {
            Fixture f = setupFixture(cfg, schema, "READY");

            // Operator opens and saves draft value
            f.tx.executeWithoutResult(s -> f.opService.open(
                    new OpenPieceOperationsRequest(f.entryId, List.of(f.poId)), "op-open-1", f.opActor));
            f.tx.executeWithoutResult(s -> f.opService.saveGrid(
                    new SaveOperatorGridRequest(f.entryId, List.of(
                            new SaveOperatorGridRequest.RowInput(f.poId, 1L, List.of(
                                    new SaveOperatorGridRequest.CellInput(f.stepParamId, JsonMapper.builder().build().readTree("10.0")))))),
                    f.opActor));

            // Race operator submit vs QC open
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<Object> subFuture = pool.submit(raceCall(ready, go, () -> f.tx.execute(s ->
                        f.opService.submit(
                                new SubmitPieceOperationsRequest(f.entryId, List.of(
                                        new SubmitPieceOperationsRequest.SubmitRowRef(f.poId, 2L))),
                                "op-sub-race",
                                f.opActor))));
                Future<Object> qcFuture = pool.submit(raceCall(ready, go, () -> f.tx.execute(s ->
                        f.qcService.open(
                                new OpenQcPieceOperationsRequest(f.scProductId, f.stepId, List.of(f.poId)),
                                "qc-open-race",
                                f.qc1Actor))));

                assertTrue(ready.await(10, TimeUnit.SECONDS));
                go.countDown();

                Object subRes = subFuture.get(30, TimeUnit.SECONDS);
                Object qcRes = qcFuture.get(30, TimeUnit.SECONDS);

                // Operator submit must succeed
                assertTrue(subRes instanceof com.velan.production.execution.api.SubmitPieceOperationsResponse,
                        "Expected operator submit to succeed, got: " + subRes);
                String finalStatus = f.jdbc.queryForObject(
                        "SELECT status FROM piece_operations WHERE id = ?", String.class, f.poId);
                if (qcRes instanceof OpenQcPieceOperationsResponse) {
                    assertEquals("QC_IN_PROGRESS", finalStatus);
                } else {
                    assertTrue(qcRes instanceof BusinessRuleException,
                            "If QC open ran before submit, expected BusinessRuleException (422), got: " + qcRes);
                    assertEquals("QC_PENDING", finalStatus);
                }
            }
        });
    }

    @Test
    void qcOpenVsScCancel_consistentOutcomeWithNoSplitState() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p26_race_cancel", (conn, schema) -> {
            Fixture f = setupFixture(cfg, schema, "QC_PENDING");

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<Object> cancelFuture = pool.submit(raceCall(ready, go, () -> f.tx.execute(s -> {
                    f.jdbc.update(
                            "UPDATE sc_headers SET status = 'CANCELLED', cancel_reason = 'Customer cancelled SC order', cancelled_by = ?, cancelled_at = NOW() WHERE id = ?",
                            f.pmId, f.scId);
                    return "CANCELLED";
                })));
                Future<Object> qcFuture = pool.submit(raceCall(ready, go, () -> f.tx.execute(s ->
                        f.qcService.open(
                                new OpenQcPieceOperationsRequest(f.scProductId, f.stepId, List.of(f.poId)),
                                "qc-cancel-race",
                                f.qc1Actor))));

                assertTrue(ready.await(10, TimeUnit.SECONDS));
                go.countDown();

                Object cancelRes = cancelFuture.get(30, TimeUnit.SECONDS);
                Object qcRes = qcFuture.get(30, TimeUnit.SECONDS);

                assertEquals("CANCELLED", cancelRes);
                assertEquals("CANCELLED", f.jdbc.queryForObject(
                        "SELECT status FROM sc_headers WHERE id = ?", String.class, f.scId));
                String opStatus = f.jdbc.queryForObject(
                        "SELECT status FROM piece_operations WHERE id = ?", String.class, f.poId);
                if (qcRes instanceof OpenQcPieceOperationsResponse) {
                    assertEquals("QC_IN_PROGRESS", opStatus);
                } else {
                    assertTrue(qcRes instanceof BusinessRuleException,
                            "Expected BusinessRuleException when SC cancelled first, got: " + qcRes);
                    assertEquals("QC_PENDING", opStatus);
                }
            }
        });
    }

    private static Callable<Object> raceCall(CountDownLatch ready, CountDownLatch go, Callable<Object> action) {
        return () -> {
            ready.countDown();
            go.await(10, TimeUnit.SECONDS);
            try {
                return action.call();
            } catch (Exception ex) {
                return ex;
            }
        };
    }

    private static Fixture setupFixture(DatabaseTestSupport.DbConfig cfg, String schema, String initialOpStatus) {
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
        QcExecutionService qcService = new QcExecutionService(
                new JdbcQcExecutionRepository(providerOf(jdbc)), scopeResolver, idem, audit, mapper, Clock.systemUTC());
        OperatorExecutionService opService = new OperatorExecutionService(
                new JdbcOperatorExecutionRepository(providerOf(jdbc)), idem, audit, mapper, Clock.systemUTC());

        UUID pmId = seedUser(jdbc, "PM Race", "pm_p26r_" + UUID.randomUUID().toString().substring(0, 8), "PM");
        UUID opId = seedUser(jdbc, "Op Race", "op_p26r_" + UUID.randomUUID().toString().substring(0, 8), "OPERATOR");
        UUID qc1Id = seedUser(jdbc, "QC1 Race", "qc1_p26r_" + UUID.randomUUID().toString().substring(0, 8), "QC");
        UUID qc2Id = seedUser(jdbc, "QC2 Race", "qc2_p26r_" + UUID.randomUUID().toString().substring(0, 8), "QC");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Race Sec')", secId, "S-" + secId.toString().substring(0, 6));
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), opId, secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qc1Id, secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), qc2Id, secId);

        UUID operationId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Turn', ?, 'IN_HOUSE')",
                operationId, "OP-" + operationId.toString().substring(0, 6), secId);

        UUID prodId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", prodId, "Prod-" + prodId);
        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', 'ACTIVE', ?)",
                scId, "SC-" + scId.toString().substring(0, 8), pmId);
        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)",
                scProductId, scId, prodId);
        jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) VALUES (?, ?, ?, 'ISSUED', 'MANUAL')",
                UUID.randomUUID(), scProductId, scId);
        UUID stepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                stepId, scId, scProductId, operationId);
        UUID stepParamId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order) VALUES (?, ?, ?, ?, 'OD', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 1)",
                stepParamId, scId, scProductId, stepId);
        jdbc.update("INSERT INTO sc_product_dynamic_values (id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) VALUES (?, ?, ?, ?, ?, 9.5, 10.5, 10.0, ?)",
                UUID.randomUUID(), scId, scProductId, stepId, stepParamId, pmId);

        UUID pieceId = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, ?, 'IN_PRODUCTION')",
                pieceId, scId, scProductId, "SN-" + pieceId.toString().substring(0, 8));
        UUID poId = UUID.randomUUID();
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, ?)",
                poId, scId, pieceId, stepId, initialOpStatus);

        UUID entryId = UUID.randomUUID();
        jdbc.update("INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, CURRENT_DATE, 1, 'ACTIVE', ?)",
                entryId, scId, scProductId, stepId, operationId, opId, pmId);

        return new Fixture(
                jdbc, tx, qcService, opService,
                pmId, scId, scProductId, stepId, stepParamId, poId, entryId,
                new AuthenticatedUser(opId, "op", List.of("OPERATOR"), false),
                new AuthenticatedUser(qc1Id, "qc1", List.of("QC"), false),
                new AuthenticatedUser(qc2Id, "qc2", List.of("QC"), false));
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
            QcExecutionService qcService,
            OperatorExecutionService opService,
            UUID pmId,
            UUID scId,
            UUID scProductId,
            UUID stepId,
            UUID stepParamId,
            UUID poId,
            UUID entryId,
            AuthenticatedUser opActor,
            AuthenticatedUser qc1Actor,
            AuthenticatedUser qc2Actor) {
    }
}
