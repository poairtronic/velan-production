package com.velan.production.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.velan.production.integration.internal.application.EcrExceptionEnqueueListener;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery;
import com.velan.production.integration.internal.infrastructure.JdbcEcrOutboxEnqueueRepository;
import com.velan.production.quality.api.ExceptionExecutionCommand;
import com.velan.production.quality.api.domain.ExecutionType;
import com.velan.production.quality.internal.application.ReturnExecutionService;
import com.velan.production.quality.internal.infrastructure.JdbcExceptionExecutionRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class Phase31EventListenerContextTests {

    private static final UUID DEPT_ID = UUID.fromString("11111111-1111-4111-8111-111111111001");

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(p.getIfAvailable()).thenReturn(instance);
        org.mockito.Mockito.when(p.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(instance);
        return p;
    }

    @Test
    void rolledBackExecuteLeavesZeroOutboxRows() throws Exception {
        withListenerContext((jdbc, tx, returnService, excId, step1, actor) -> {
            tx.executeWithoutResult(status -> {
                returnService.executeBulk(
                        List.of(new ExceptionExecutionCommand(excId, ExecutionType.RETURN, step1, null, null, 1L)),
                        "ctx-rb", actor);
                status.setRollbackOnly();
            });
            assertEquals(0, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ?", Integer.class, excId.toString()));
        });
    }

    @Test
    void committedExecuteTriggersListenerAndCreatesOneOutboxRow() throws Exception {
        withListenerContext((jdbc, tx, returnService, excId, step1, actor) -> {
            tx.executeWithoutResult(status -> returnService.executeBulk(
                    List.of(new ExceptionExecutionCommand(excId, ExecutionType.RETURN, step1, null, null, 1L)),
                    "ctx-ok", actor));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ?", Integer.class, excId.toString()));
        });
    }

    @FunctionalInterface
    private interface ContextAction {
        void run(JdbcTemplate jdbc, TransactionTemplate tx, ReturnExecutionService returnService,
                 UUID excId, UUID step1, AuthenticatedUser actor);
    }

    private void withListenerContext(ContextAction action) throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "p31_ctx", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
                JdbcEcrOutboxEnqueueRepository enqueueRepo = new JdbcEcrOutboxEnqueueRepository(
                        providerOf(jdbc),
                        new JdbcEcrExceptionPayloadQuery(providerOf(jdbc)),
                        new EcrExceptionPayloadBuilder(),
                        JsonMapper.builder().build(),
                        providerOf(Clock.systemUTC()));
                ctx.registerBean(EcrExceptionEnqueueListener.class, () -> new EcrExceptionEnqueueListener(enqueueRepo));
                ctx.refresh();

                ReturnExecutionService returnService = new ReturnExecutionService(
                        new JdbcExceptionExecutionRepository(providerOf(jdbc)),
                        null, null,
                        org.mockito.Mockito.mock(AuditService.class),
                        ctx,
                        JsonMapper.builder().build(),
                        Clock.systemUTC());

                UUID userId = UUID.randomUUID();
                UUID sectionId = UUID.randomUUID();
                UUID opId = UUID.randomUUID();
                UUID prodId = UUID.randomUUID();
                UUID scId = UUID.randomUUID();
                UUID scProdId = UUID.randomUUID();
                UUID step1 = UUID.randomUUID();
                UUID step2 = UUID.randomUUID();
                jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'S-C', 'Sec')", sectionId);
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'PM', 'u.ctx', 'h', 'E-C', ?)",
                        userId, DEPT_ID);
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP-C', 'Op', ?, 'IN_HOUSE')",
                        opId, sectionId);
                jdbc.update("INSERT INTO products (id, name) VALUES (?, 'Prod')", prodId);
                UUID poId = UUID.randomUUID();
                jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-C', 'MANUAL', ?)",
                        poId, userId);
                jdbc.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) VALUES (?, 'SC-CTX', ?, 'MANUAL', 'ACTIVE', ?)",
                        scId, poId, userId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 5)", scProdId, scId, prodId);
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 1, 'OPERATION', ?, FALSE, NULL)",
                        step1, scId, scProdId, opId);
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id, is_extra_process, scoped_piece_id) VALUES (?, ?, ?, 2, 'OPERATION', ?, FALSE, NULL)",
                        step2, scId, scProdId, opId);

                UUID excId = seedDecidedReturn(jdbc, userId, scId, scProdId, step1, step2, 1);
                AuthenticatedUser actor = new AuthenticatedUser(userId, "pm@velan.test", List.of("PM"), false);

                action.run(jdbc, tx, returnService, excId, step1, actor);
            }
        });
    }

    private static UUID seedDecidedReturn(
            JdbcTemplate jdbc, UUID userId, UUID scId, UUID scProdId, UUID step1, UUID step2, int serialNo) {
        UUID pieceId = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status, is_replacement) VALUES (?, ?, ?, ?, ?, 'ON_HOLD_QC_FAILED', FALSE)",
                pieceId, scId, scProdId, serialNo, "SN-CTX-" + serialNo);
        UUID po1 = UUID.randomUUID();
        UUID po2 = UUID.randomUUID();
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'PASSED', 0)",
                po1, scId, pieceId, step1);
        jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status, version) VALUES (?, ?, ?, ?, 1, 'FAILED', 0)",
                po2, scId, pieceId, step2);
        UUID excId = UUID.randomUUID();
        jdbc.update("INSERT INTO qc_exceptions (id, sc_id, piece_id, piece_operation_id, attempt_no, exception_type, reason, status, ecr_status, raised_by, version) VALUES (?, ?, ?, ?, 1, 'QC_FAIL', 'fail', 'DECIDED', NULL, ?, 1)",
                excId, scId, pieceId, po2, userId);
        jdbc.update("INSERT INTO pm_dispositions (id, sc_id, qc_exception_id, piece_id, piece_operation_id, disposition, reason, decided_by) VALUES (?, ?, ?, ?, ?, 'RETURN_TO_EARLIER_OPERATION', 'rework', ?)",
                UUID.randomUUID(), scId, excId, pieceId, po2, userId);
        return excId;
    }
}
