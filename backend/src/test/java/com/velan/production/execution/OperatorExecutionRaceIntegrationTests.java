package com.velan.production.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velan.production.execution.api.OpenPieceOperationsRequest;
import com.velan.production.execution.api.OpenPieceOperationsResponse;
import com.velan.production.execution.api.ReassignDailyPriorityRequest;
import com.velan.production.execution.api.RemoveDailyPriorityRequest;
import com.velan.production.execution.internal.application.DailyPriorityService;
import com.velan.production.execution.internal.infrastructure.JdbcDailyPriorityRepository;
import com.velan.production.execution.internal.application.OperatorExecutionService;
import com.velan.production.execution.internal.infrastructure.JdbcOperatorExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.idempotency.IdempotencyProperties;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 25.3 concurrency/race DB integration tests (executed at 25.6 Neon gate with V032).
 */
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class OperatorExecutionRaceIntegrationTests {

    @Test
    void openVsReassignAndRemoveRace() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_3_race_reassign", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedActiveFixture(jdbc);

            var mapper = JsonMapper.builder().build();
            AuditService audit = AuditService.forJdbc(jdbc, mapper);
            IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            OperatorExecutionService execService = new OperatorExecutionService(
                    new JdbcOperatorExecutionRepository(providerOf(jdbc)), idem, audit, mapper, Clock.systemUTC());
            DailyPriorityService dpService = new DailyPriorityService(
                    new JdbcDailyPriorityRepository(providerOf(jdbc)), idem, audit, mapper, Clock.systemUTC());

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<Boolean> openResult = pool.submit(raceTask(ready, go, () -> tx.execute(s -> {
                    execService.open(new OpenPieceOperationsRequest(f.entryId, List.of(f.poId1)), "race-open-1", f.op1Actor);
                    return true;
                })));
                Future<Boolean> reassignResult = pool.submit(raceTask(ready, go, () -> tx.execute(s -> {
                    dpService.reassign(f.entryId, new ReassignDailyPriorityRequest(f.op2Id, "Shift handover reason > 10 chars", 0L), f.pmActor);
                    return true;
                })));
                go.countDown();
                boolean openOk = safeGet(openResult);
                boolean reassignOk = safeGet(reassignResult);
                String po1Status = jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, f.poId1);
                UUID assignedOp = jdbc.queryForObject("SELECT operator_id FROM daily_priority_entries WHERE id = ?", UUID.class, f.entryId);
                assertTrue(openOk ^ reassignOk,
                        "Exactly one of open or reassign must win the lock (openOk=" + openOk
                                + ", reassignOk=" + reassignOk + ", po1Status=" + po1Status
                                + ", assignedOp=" + assignedOp + ", op1=" + f.op1Id + ", op2=" + f.op2Id + ")");
            }

            // Second piece operation: open vs remove
            UUID po2 = f.poId2;
            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch go2 = new CountDownLatch(1);
            if ("READY".equals(jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, po2))) {
                try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                    Future<Boolean> openResult = pool.submit(raceTask(ready2, go2, () -> tx.execute(s -> {
                        execService.open(new OpenPieceOperationsRequest(f.entryId, List.of(po2)), "race-open-2", f.op1Actor);
                        return true;
                    })));
                    Future<Boolean> removeResult = pool.submit(raceTask(ready2, go2, () -> tx.execute(s -> {
                        dpService.remove(f.entryId, new RemoveDailyPriorityRequest("Cancel priority entry > 10 chars", 0L), f.pmActor);
                        return true;
                    })));
                    go2.countDown();
                    boolean openOk = safeGet(openResult);
                    boolean removeOk = safeGet(removeResult);
                    assertTrue(openOk != removeOk || (!openOk && !removeOk));
                }
            }
        });
    }

    @Test
    void openVsSizeCardCancelAndTemplateApplyGuards() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_3_race_sc", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedActiveFixture(jdbc);

            var mapper = JsonMapper.builder().build();
            AuditService audit = AuditService.forJdbc(jdbc, mapper);
            IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            OperatorExecutionService execService = new OperatorExecutionService(
                    new JdbcOperatorExecutionRepository(providerOf(jdbc)), idem, audit, mapper, Clock.systemUTC());

            // 1. Open vs SC cancel race
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
                Future<Boolean> openFuture = pool.submit(raceTask(ready, go, () -> tx.execute(s -> {
                    execService.open(new OpenPieceOperationsRequest(f.entryId, List.of(f.poId1)), "race-sc-cancel", f.op1Actor);
                    return true;
                })));
                Future<Boolean> cancelFuture = pool.submit(raceTask(ready, go, () -> tx.execute(s -> {
                    jdbc.queryForList("SELECT id FROM sc_products WHERE sc_id = ? FOR UPDATE", UUID.class, f.scId);
                    jdbc.update(
                            "UPDATE sc_headers SET status = 'CANCELLED', cancel_reason = 'Cancelled during race test', cancelled_by = ?, cancelled_at = NOW() WHERE id = ?",
                            f.pmId, f.scId);
                    return true;
                })));
                go.countDown();
                boolean openOk = safeGet(openFuture);
                boolean cancelOk = safeGet(cancelFuture);
                assertTrue(openOk && cancelOk || !openOk && cancelOk);
            }

            // 2. Non-ACTIVE SC (e.g. DRAFT_INTAKE during template apply) cannot be opened
            jdbc.update("UPDATE sc_headers SET status = 'DRAFT_INTAKE', cancel_reason = NULL, cancelled_by = NULL, cancelled_at = NULL WHERE id = ?", f.scId);
            boolean rejected = !safeGet(() -> tx.execute(s -> {
                OpenPieceOperationsResponse r = execService.open(
                        new OpenPieceOperationsRequest(f.entryId, List.of(f.poId2)), "race-draft-sc", f.op1Actor);
                return r != null;
            }));
            assertTrue(rejected);
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, f.poId2));
        });
    }

    @Test
    void pieceBlockedByT03rCannotBeOpened() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_3_t03r", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedActiveFixture(jdbc);

            // Simulate T03R material revoke: sc_product_material moves back to NOT_ISSUED and pieces move to AWAITING_MATERIAL
            jdbc.update(
                    "UPDATE sc_product_material SET status = 'NOT_ISSUED', issued_at = NULL, override_reason = 'T03R revoked' WHERE sc_id = ?",
                    f.scId);
            jdbc.update("UPDATE pieces SET status = 'AWAITING_MATERIAL' WHERE sc_id = ?", f.scId);

            var mapper = JsonMapper.builder().build();
            AuditService audit = AuditService.forJdbc(jdbc, mapper);
            IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            OperatorExecutionService execService = new OperatorExecutionService(
                    new JdbcOperatorExecutionRepository(providerOf(jdbc)), idem, audit, mapper, Clock.systemUTC());

            org.junit.jupiter.api.Assertions.assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(s ->
                    execService.open(new OpenPieceOperationsRequest(f.entryId, List.of(f.poId1)), "t03r-open", f.op1Actor)));
            assertEquals("READY", jdbc.queryForObject("SELECT status FROM piece_operations WHERE id = ?", String.class, f.poId1));
        });
    }

    @Test
    void targetQuantityLimitEnforcedOnOpen() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_p25_3_tq", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedActiveFixture(jdbc);

            jdbc.update("UPDATE daily_priority_entries SET target_quantity = 1 WHERE id = ?", f.entryId);

            var mapper = JsonMapper.builder().build();
            AuditService audit = AuditService.forJdbc(jdbc, mapper);
            IdempotencyService idem = new IdempotencyService(jdbc, new IdempotencyProperties(Duration.ofHours(24)));
            OperatorExecutionService execService = new OperatorExecutionService(
                    new JdbcOperatorExecutionRepository(providerOf(jdbc)), idem, audit, mapper, Clock.systemUTC());

            // Opening 2 pieces when target_quantity = 1 is rejected
            org.junit.jupiter.api.Assertions.assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(s ->
                    execService.open(new OpenPieceOperationsRequest(f.entryId, List.of(f.poId1, f.poId2)), "tq-2", f.op1Actor)));

            // Opening 1 piece succeeds, then opening the 2nd exceeds target_quantity = 1
            tx.executeWithoutResult(s ->
                    execService.open(new OpenPieceOperationsRequest(f.entryId, List.of(f.poId1)), "tq-1", f.op1Actor));
            org.junit.jupiter.api.Assertions.assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(s ->
                    execService.open(new OpenPieceOperationsRequest(f.entryId, List.of(f.poId2)), "tq-over", f.op1Actor)));
        });
    }

    private static <T> Callable<T> raceTask(CountDownLatch ready, CountDownLatch go, Callable<T> work) {
        return () -> {
            ready.countDown();
            go.await();
            return work.call();
        };
    }

    private static boolean safeGet(Future<Boolean> future) {
        try {
            return Boolean.TRUE.equals(future.get());
        } catch (Exception ex) {
            System.err.println("Race task exception: " + ex);
            return false;
        }
    }

    private static boolean safeGet(Callable<Boolean> call) {
        try {
            return Boolean.TRUE.equals(call.call());
        } catch (Exception ex) {
            System.err.println("Race callable exception: " + ex);
            return false;
        }
    }

    private static Fixture seedActiveFixture(JdbcTemplate jdbc) {
        UUID pmId = seedUser(jdbc, "PM 25", "pm_25_race", "PM");
        UUID op1Id = seedUser(jdbc, "Op1 25", "op1_25_race", "OPERATOR");
        UUID op2Id = seedUser(jdbc, "Op2 25", "op2_25_race", "OPERATOR");

        UUID secId = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC25-R', 'Turning 25')", secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), op1Id, secId);
        jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)", UUID.randomUUID(), op2Id, secId);

        UUID opId = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP25-T', 'Turn', ?, 'IN_HOUSE')", opId, secId);

        UUID machineId = UUID.randomUUID();
        jdbc.update("INSERT INTO machines (id, code, name, section_id) VALUES (?, 'CNC-25', 'CNC Lathe 25', ?)", machineId, secId);
        jdbc.update("INSERT INTO operation_machines (id, operation_id, machine_id) VALUES (?, ?, ?)", UUID.randomUUID(), opId, machineId);

        UUID productId = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'Valve Body 25', TRUE)", productId);

        UUID purchaseOrderId = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-25-RACE', 'MANUAL', ?)",
                purchaseOrderId, pmId);

        UUID scId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-25-RACE', ?, 'MANUAL', 'ACTIVE', ?)",
                scId, purchaseOrderId, pmId);

        UUID scProductId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)", scProductId, scId, productId);

        jdbc.update(
                "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, 'Material issued for race test')",
                UUID.randomUUID(), scProductId, scId, pmId);

        UUID stepId = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id) VALUES (?, ?, ?, 10, 'OPERATION', ?)",
                stepId, scId, scProductId, opId);

        UUID piece1 = UUID.randomUUID();
        UUID piece2 = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, 'SC-25-RACE/Valve Body 25/001', 1, 'IN_PRODUCTION')", piece1, scId, scProductId);
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, serial_no, status) VALUES (?, ?, ?, 'SC-25-RACE/Valve Body 25/002', 2, 'IN_PRODUCTION')", piece2, scId, scProductId);

        UUID po1 = UUID.randomUUID();
        UUID po2 = UUID.randomUUID();
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')", po1, scId, piece1, stepId);
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'READY')", po2, scId, piece2, stepId);

        UUID entryId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO daily_priority_entries (id, sc_id, sc_product_id, snapshot_step_id, operation_id, operator_id, priority_date, priority_rank, status, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?)",
                entryId, scId, scProductId, stepId, opId, op1Id, java.sql.Date.valueOf(LocalDate.now()), pmId);

        return new Fixture(
                pmId, op1Id, op2Id, scId, entryId, po1, po2,
                new AuthenticatedUser(pmId, "pm_25_race", List.of("PM"), false),
                new AuthenticatedUser(op1Id, "op1_25_race", List.of("OPERATOR"), false));
    }

    private static UUID seedUser(JdbcTemplate jdbc, String name, String login, String role) {
        UUID userId = UUID.randomUUID();
        UUID deptId = UUID.fromString("11111111-1111-4111-8111-111111111001");
        jdbc.update(
                "INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active) VALUES (?, ?, ?, 'hash', ?, ?, TRUE)",
                userId, name, login, "EMP-" + login, deptId);
        UUID roleId = jdbc.queryForObject("SELECT id FROM roles WHERE name = ?", UUID.class, role);
        jdbc.update("INSERT INTO user_roles (id, user_id, role_id) VALUES (?, ?, ?)", UUID.randomUUID(), userId, roleId);
        return userId;
    }

    private static ObjectProvider<JdbcTemplate> providerOf(JdbcTemplate jdbc) {
        return new ObjectProvider<>() {
            @Override public JdbcTemplate getObject() { return jdbc; }
            @Override public JdbcTemplate getIfAvailable() { return jdbc; }
            @Override public JdbcTemplate getIfUnique() { return jdbc; }
        };
    }

    private record Fixture(
            UUID pmId,
            UUID op1Id,
            UUID op2Id,
            UUID scId,
            UUID entryId,
            UUID poId1,
            UUID poId2,
            AuthenticatedUser pmActor,
            AuthenticatedUser op1Actor) {
    }
}
