package com.velan.production.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.velan.production.integration.api.EcrOutboxEnqueuePort.EnqueueResult;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder;
import com.velan.production.integration.internal.infrastructure.EcrExceptionEnqueueSweepJob;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties.EcrProperties;
import com.velan.production.integration.internal.infrastructure.IntegrationProperties.RmProperties;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery;
import com.velan.production.integration.internal.infrastructure.JdbcEcrOutboxEnqueueRepository;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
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
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class EcrOutboxEnqueueDbTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    @Test
    void enqueueSingleAndDuplicateSkipsAlreadyQueued() throws Exception {
        withEnqueueFixture((jdbc, repo, sweep, userId, opId, prodId, activeSc, noPoSc, cancelledSc) -> {
            UUID excOne = seedException(jdbc, userId, opId, prodId, activeSc, 1, "EXECUTED", Instant.now(), "REJECT_AND_RESTART");

            EnqueueResult r1 = repo.enqueue(List.of(excOne));
            assertEquals(new EnqueueResult(1, 0, 0, 0), r1);
            EnqueueResult rDup = repo.enqueue(List.of(excOne));
            assertEquals(new EnqueueResult(0, 1, 0, 0), rDup);
            assertNotNull(jdbc.queryForObject("SELECT ecr_outbox_event_id FROM qc_exceptions WHERE id = ?", UUID.class, excOne));
            assertEquals("PENDING", jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excOne));
        });
    }

    @Test
    void enqueueSkipsCancelledExceptionMissingPoAndCancelledScWhileAllowingResolved() throws Exception {
        withEnqueueFixture((jdbc, repo, sweep, userId, opId, prodId, activeSc, noPoSc, cancelledSc) -> {
            UUID excResolved = seedException(jdbc, userId, opId, prodId, activeSc, 2, "RESOLVED", Instant.now(), "EXTRA_PROCESS");
            UUID excCancelled = seedException(jdbc, userId, opId, prodId, activeSc, 3, "CANCELLED", Instant.now(), "REJECT_AND_RESTART");
            UUID excMissingPo = seedException(jdbc, userId, opId, prodId, noPoSc, 1, "EXECUTED", Instant.now(), "REJECT_AND_RESTART");
            UUID excCancelledSc = seedException(jdbc, userId, opId, prodId, cancelledSc, 1, "EXECUTED", Instant.now(), "REJECT_AND_RESTART");

            EnqueueResult rMixed = repo.enqueue(List.of(excResolved, excCancelled, excMissingPo, excCancelledSc));
            assertEquals(1, rMixed.enqueued());
            assertEquals(1, rMixed.skippedMissingPo());
            assertNull(jdbc.queryForObject("SELECT ecr_outbox_event_id FROM qc_exceptions WHERE id = ?", UUID.class, excMissingPo));
            assertNull(jdbc.queryForObject("SELECT ecr_status FROM qc_exceptions WHERE id = ?", String.class, excMissingPo));
            assertNull(jdbc.queryForObject("SELECT ecr_outbox_event_id FROM qc_exceptions WHERE id = ?", UUID.class, excCancelled));
            assertNull(jdbc.queryForObject("SELECT ecr_outbox_event_id FROM qc_exceptions WHERE id = ?", UUID.class, excCancelledSc));
        });
    }

    @Test
    void concurrentEnqueueAndSweepOn150ExceptionsProducesExactly150Rows() throws Exception {
        withEnqueueFixture((jdbc, repo, sweep, userId, opId, prodId, activeSc, noPoSc, cancelledSc) -> {
            List<UUID> bulk150 = new ArrayList<>(150);
            for (int i = 10; i < 160; i++) {
                bulk150.add(seedException(jdbc, userId, opId, prodId, activeSc, i, "EXECUTED", Instant.now(), "REJECT_AND_RESTART"));
            }

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            Future<EnqueueResult> f1 = pool.submit(() -> { start.await(); return repo.enqueue(bulk150); });
            Future<Integer> f2 = pool.submit(() -> { start.await(); return sweep.runOnce(); });
            start.countDown();
            f1.get(30, TimeUnit.SECONDS);
            f2.get(30, TimeUnit.SECONDS);
            pool.shutdown();

            Integer outboxCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'ECR_EXCEPTION_RAISED'", Integer.class);
            assertEquals(150, outboxCount);
        });
    }

    @FunctionalInterface
    private interface EnqueueAction {
        void run(JdbcTemplate jdbc, JdbcEcrOutboxEnqueueRepository repo, EcrExceptionEnqueueSweepJob sweep,
                 UUID userId, UUID opId, UUID prodId, UUID activeSc, UUID noPoSc, UUID cancelledSc) throws Exception;
    }

    private void withEnqueueFixture(EnqueueAction action) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p31_enq", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            JdbcEcrExceptionPayloadQuery query = new JdbcEcrExceptionPayloadQuery(providerOf(jdbc));
            JdbcEcrOutboxEnqueueRepository repo = new JdbcEcrOutboxEnqueueRepository(
                    providerOf(jdbc), query, new EcrExceptionPayloadBuilder(),
                    JsonMapper.builder().build(), providerOf(Clock.systemUTC()));
            IntegrationProperties props = new IntegrationProperties(
                    RmProperties.disabledDefaults(),
                    EcrProperties.disabledDefaults());
            assertEquals(EcrConnectorMode.DISABLED, props.ecr().effectiveMode());
            EcrExceptionEnqueueSweepJob sweep = new EcrExceptionEnqueueSweepJob(providerOf(jdbc), repo, props);

            UUID sectionId = insertSection(jdbc);
            UUID userId = insertUser(jdbc);
            UUID opId = insertOp(jdbc, sectionId);
            UUID prodId = insertProduct(jdbc);

            UUID activeSc = insertSc(jdbc, userId, "SC-P31-ACT", "PO-100", "ACTIVE");
            UUID noPoSc = insertSc(jdbc, userId, "SC-P31-NOPO", null, "ACTIVE");
            UUID cancelledSc = insertSc(jdbc, userId, "SC-P31-CAN", "PO-200", "CANCELLED");

            action.run(jdbc, repo, sweep, userId, opId, prodId, activeSc, noPoSc, cancelledSc);
        });
    }

    private static UUID insertSection(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, ?, 'Sec')", id, "S-" + id.toString().substring(0, 6));
        return id;
    }

    private static UUID insertUser(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'QC1', ?, 'h', ?, ?)",
                id, "u." + id.toString().substring(0, 8), "E-" + id.toString().substring(0, 6), DEPT_ID);
        return id;
    }

    private static UUID insertOp(JdbcTemplate jdbc, UUID sectionId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op1', ?, 'IN_HOUSE')",
                id, "OP-" + id.toString().substring(0, 6), sectionId);
        return id;
    }

    private static UUID insertProduct(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO products (id, name) VALUES (?, ?)", id, "Prod-" + id.toString().substring(0, 6));
        return id;
    }

    private static UUID insertSc(JdbcTemplate jdbc, UUID userId, String scNumber, String poNumber, String status) {
        UUID poId = null;
        if (poNumber != null) {
            poId = UUID.randomUUID();
            jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                    poId, poNumber, userId);
        }
        UUID id = UUID.randomUUID();
        if ("CANCELLED".equals(status)) {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by, cancelled_at, cancelled_by, cancel_reason) VALUES (?, ?, ?, 'MANUAL', ?, ?, NOW(), ?, 'test cancel')",
                    id, scNumber, poId, status, userId, userId);
        } else {
            jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, ?, ?, 'MANUAL', ?, ?)",
                    id, scNumber, poId, status, userId);
        }
        return id;
    }

    private static UUID seedException(
            JdbcTemplate jdbc, UUID userId, UUID opId, UUID prodId, UUID scId,
            int serialNo, String status, Instant executedAt, String disp) {
        UUID scProdId = jdbc.query(
                "SELECT id FROM sc_products WHERE sc_id = ? AND product_id = ?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, scId, prodId);
        if (scProdId == null) {
            scProdId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 150)", scProdId, scId, prodId);
        }
        UUID stepId = jdbc.query(
                "SELECT id FROM sc_product_template_steps WHERE sc_id = ? AND sc_product_id = ? AND step_order = 1 AND is_extra_process = FALSE",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, scId, scProdId);
        if (stepId == null) {
            stepId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE, NULL)",
                    stepId, scId, scProdId, opId);
        }
        UUID pieceId = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED', FALSE)",
                pieceId, scId, scProdId, serialNo, "SN-" + scId.toString().substring(0, 4) + "-" + serialNo);
        UUID poId = UUID.randomUUID();
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'FAILED', 0)",
                poId, scId, pieceId, stepId);
        UUID excId = UUID.randomUUID();
        jdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, executed_at, executed_by, version) VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'fail', ?, NULL, ?, ?, ?, 1)",
                excId, scId, pieceId, poId, status, userId, executedAt == null ? null : java.sql.Timestamp.from(executedAt), userId);
        jdbc.update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) VALUES (?, ?, ?, ?, ?, ?, 'pm reason', ?)",
                UUID.randomUUID(), scId, excId, pieceId, poId, disp, userId);
        return excId;
    }
}
