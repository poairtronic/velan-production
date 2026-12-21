package com.velan.production.order.api;

import com.velan.production.engineering.api.ProcessTemplateCreateRequest;
import com.velan.production.engineering.api.ProcessTemplateDetailResponse;
import com.velan.production.engineering.api.ProcessTemplateVersionRequest;
import com.velan.production.engineering.api.TemplateApplyPreviewRequest;
import com.velan.production.engineering.api.TemplateApplyPreviewResponse;
import com.velan.production.engineering.api.TemplateApplySaveRequest;
import com.velan.production.engineering.internal.application.ProcessTemplateService;
import com.velan.production.engineering.internal.application.TemplateApplyService;
import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcTemplateApplyRepository;
import com.velan.production.order.internal.application.OrderProductResolver;
import com.velan.production.order.internal.application.ProductTemplateSelectionService;
import com.velan.production.order.internal.application.PurchaseOrderService;
import com.velan.production.order.internal.application.SizeCardProductService;
import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ApiException;
import com.velan.production.shared.error.ErrorResponse;
import com.velan.production.shared.error.GlobalExceptionHandler;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderHardeningConcurrencyTests {

    @Test
    void deadlockAndSerializationFailureMapTo409() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ResponseEntity<ErrorResponse> r1 = handler.handleConcurrencyFailure(
                new CannotAcquireLockException("deadlock", new SQLException("deadlock detected", "40P01")));
        assertEquals(HttpStatus.CONFLICT, r1.getStatusCode());
        assertEquals("ERR_CONFLICT", r1.getBody().code());

        ResponseEntity<ErrorResponse> r2 = handler.handleUnexpected(
                new RuntimeException("wrapped", new SQLException("could not serialize", "40001")));
        assertEquals(HttpStatus.CONFLICT, r2.getStatusCode());
        assertEquals("ERR_CONFLICT", r2.getBody().code());
    }

    @Test
    void sizeCardStartedPublishedOnlyAfterCommit() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_16_6_evt", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Fixture f = seedBasicFixture(conn, ds, jdbc);

            List<Object> events = Collections.synchronizedList(new ArrayList<>());
            Harness h = buildHarness(ds, jdbc, events);
            setUser(f.userId(), "PM");
            try {
                // 1. Forced rollback after startProduction -> 0 events, status stays DRAFT_INTAKE
                try {
                    tx.executeWithoutResult(status -> {
                        h.scService().startProduction(f.scId(), new SizeCardStartRequest(0L));
                        throw new IllegalStateException("Forced rollback");
                    });
                } catch (IllegalStateException ignored) {
                }
                assertEquals(0, events.size(), "Rolled-back transaction must publish zero events");
                assertEquals(ScStatus.DRAFT_INTAKE, h.scService().getDetail(f.scId()).status());

                // 2. Successful commit -> exactly 1 event
                tx.executeWithoutResult(status -> h.scService().startProduction(f.scId(), new SizeCardStartRequest(0L)));
                assertEquals(1, events.size(), "Committed transaction must publish exactly one event");
                assertEquals(ScStatus.ACTIVE, h.scService().getDetail(f.scId()).status());
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    @Test
    void startVsProductAddUpdateDeleteSelectionApplyCancelAndParallelStartsSerializeCleanly() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_16_6_conc", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            // 1. start vs product add
            Fixture fAdd = seedBasicFixture(conn, ds, jdbc);
            Harness h = buildHarness(ds, jdbc, Collections.synchronizedList(new ArrayList<>()));
            raceTwo(tx, fAdd.userId(),
                    () -> h.scService().startProduction(fAdd.scId(), new SizeCardStartRequest(0L)),
                    () -> h.productService().addProduct(fAdd.scId(), new AddSizeCardProductRequest("Extra Prod Add", 5, true)));

            // 2. start vs product PUT
            Fixture fPut = seedBasicFixture(conn, ds, jdbc);
            raceTwo(tx, fPut.userId(),
                    () -> h.scService().startProduction(fPut.scId(), new SizeCardStartRequest(0L)),
                    () -> h.productService().updateProduct(fPut.scId(), fPut.scProdId(),
                            new UpdateSizeCardProductRequest("Prod " + fPut.scProdId(), 20, 0L, false)));

            // 3. start vs product DELETE
            Fixture fDel = seedBasicFixture(conn, ds, jdbc);
            raceTwo(tx, fDel.userId(),
                    () -> h.scService().startProduction(fDel.scId(), new SizeCardStartRequest(0L)),
                    () -> h.productService().deleteProduct(fDel.scId(), fDel.scProdId(), 0L));

            // 4. start vs template selection
            Fixture fSel = seedBasicFixture(conn, ds, jdbc);
            raceTwo(tx, fSel.userId(),
                    () -> h.scService().startProduction(fSel.scId(), new SizeCardStartRequest(0L)),
                    () -> h.selectionService().selectTemplate(fSel.scId(), fSel.scProdId(),
                            new SelectProductTemplateRequest(fSel.tpl2Id(), 0L)));

            // 5. start vs TemplateApplyService
            Fixture fApp = seedBasicFixture(conn, ds, jdbc);
            List<UUID> proposed = List.of(fApp.op1(), fApp.op2());
            setUser(fApp.userId(), "PM");
            TemplateApplyPreviewResponse preview = h.applyService().preview(
                    fApp.tpl1Id(), new TemplateApplyPreviewRequest(fApp.tpl1Version(), proposed));
            SecurityContextHolder.clearContext();
            raceTwo(tx, fApp.userId(),
                    () -> h.scService().startProduction(fApp.scId(), new SizeCardStartRequest(0L)),
                    () -> h.applyService().saveWithApply(fApp.tpl1Id(),
                            new TemplateApplySaveRequest(fApp.tpl1Version(), fApp.tpl1Name(), null, proposed, true, preview.previewToken())));

            // 6. cancel vs start (exactly one wins)
            Fixture fCan = seedBasicFixture(conn, ds, jdbc);
            int cancelStartWins = raceTwoCountWins(tx, fCan.userId(),
                    () -> h.scService().startProduction(fCan.scId(), new SizeCardStartRequest(0L)),
                    () -> h.scService().cancel(fCan.scId(), new CancelRecordRequest("Admin cancelled in race", 0L)));
            assertEquals(1, cancelStartWins, "Exactly one of cancel vs start must win");

            // 7. two parallel starts (exactly one wins)
            Fixture fTwoStarts = seedBasicFixture(conn, ds, jdbc);
            int startWins = raceTwoCountWins(tx, fTwoStarts.userId(),
                    () -> h.scService().startProduction(fTwoStarts.scId(), new SizeCardStartRequest(0L)),
                    () -> h.scService().startProduction(fTwoStarts.scId(), new SizeCardStartRequest(0L)));
            assertEquals(1, startWins, "Exactly one parallel start must win");

            // 8. product edit vs template selection (same scProductId)
            Fixture fEditSel = seedBasicFixture(conn, ds, jdbc);
            int editSelWins = raceTwoCountWins(tx, fEditSel.userId(),
                    () -> h.productService().updateProduct(fEditSel.scId(), fEditSel.scProdId(),
                            new UpdateSizeCardProductRequest("Prod " + fEditSel.scProdId(), 25, 0L, false)),
                    () -> h.selectionService().selectTemplate(fEditSel.scId(), fEditSel.scProdId(),
                            new SelectProductTemplateRequest(fEditSel.tpl2Id(), 0L)));
            assertEquals(1, editSelWins, "Exactly one version=0 mutation should win on same sc_product");
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_product_template_steps WHERE sc_product_id = ? AND node_type = 'DESIGN'",
                    Integer.class, fEditSel.scProdId()));
        });
    }

    private static void raceTwo(TransactionTemplate tx, UUID userId, Runnable r1, Runnable r2) throws Exception {
        raceTwoCountWins(tx, userId, r1, r2);
    }

    private static int raceTwoCountWins(TransactionTemplate tx, UUID userId, Runnable r1, Runnable r2) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch latch = new CountDownLatch(1);
            Future<Boolean> f1 = pool.submit(() -> runTx(tx, userId, latch, r1));
            Future<Boolean> f2 = pool.submit(() -> runTx(tx, userId, latch, r2));
            latch.countDown();
            return (f1.get() ? 1 : 0) + (f2.get() ? 1 : 0);
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean runTx(TransactionTemplate tx, UUID userId, CountDownLatch latch, Runnable action) throws Exception {
        latch.await();
        setUser(userId, "PM");
        try {
            tx.executeWithoutResult(status -> action.run());
            return true;
        } catch (ApiException ex) {
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static Fixture seedBasicFixture(java.sql.Connection conn, DataSource ds, JdbcTemplate jdbc) throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        UUID deptId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        UUID op1 = UUID.randomUUID();
        UUID op2 = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();

        try (Statement st = conn.createStatement()) {
            st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D" + tag + "', 'Dept " + tag + "')");
            st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'S" + tag + "', 'Sec " + tag + "')");
            st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                    + "VALUES ('" + userId + "', 'User " + tag + "', 'u_" + tag + "', 'hash', 'EMP-" + tag + "', '" + deptId + "')");
            st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, active) "
                    + "VALUES ('" + paramId + "', 'P" + tag + "', 'Len " + tag + "', 'STATIC', 'NUMERIC', 'mm', 10.0, TRUE)");
            st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                    + "VALUES ('" + op1 + "', 'OP1-" + tag + "', 'Turn " + tag + "', '" + secId + "', 'IN_HOUSE', TRUE)");
            st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                    + "VALUES ('" + op2 + "', 'OP2-" + tag + "', 'Mill " + tag + "', '" + secId + "', 'IN_HOUSE', TRUE)");
            st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                    + "VALUES ('" + UUID.randomUUID() + "', '" + op1 + "', '" + paramId + "', 1)");
            st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                    + "VALUES ('" + UUID.randomUUID() + "', '" + op2 + "', '" + paramId + "', 1)");
            st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodId + "', 'Prod " + scProdId + "', TRUE)");
            st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                    + "VALUES ('" + poId + "', 'PO-" + tag + "', 'MANUAL', 'ACTIVE', '" + userId + "')");
            st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                    + "VALUES ('" + scId + "', 'SC-" + tag + "', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
            st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                    + "VALUES ('" + scProdId + "', '" + scId + "', '" + prodId + "', 10)");
        }

        Harness h = buildHarness(ds, jdbc, Collections.synchronizedList(new ArrayList<>()));
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        setUser(userId, "PM");
        try {
            String tpl1Name = "Tpl1-" + tag;
            ProcessTemplateDetailResponse tpl1 = h.templateService().create(
                    new ProcessTemplateCreateRequest("T1-" + tag, tpl1Name, null, List.of(op1)));
            tpl1 = h.templateService().activate(tpl1.id(), new ProcessTemplateVersionRequest(tpl1.version()));

            ProcessTemplateDetailResponse tpl2 = h.templateService().create(
                    new ProcessTemplateCreateRequest("T2-" + tag, "Tpl2-" + tag, null, List.of(op1, op2)));
            tpl2 = h.templateService().activate(tpl2.id(), new ProcessTemplateVersionRequest(tpl2.version()));

            UUID tpl1Id = tpl1.id();
            tx.executeWithoutResult(s -> h.selectionService().selectTemplate(
                    scId, scProdId, new SelectProductTemplateRequest(tpl1Id, 0L)));
            // Reset sc_products.version back to 0 for clean test preconditions
            jdbc.update("UPDATE sc_products SET version = 0, design_confirmed = TRUE WHERE id = ?", scProdId);
            jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                    + "VALUES (?, ?, ?, 'ISSUED', 'MANUAL') ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'",
                    UUID.randomUUID(), scProdId, scId);

            return new Fixture(userId, scId, scProdId, tpl1Id, tpl1.version(), tpl1Name, tpl2.id(), op1, op2);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static Harness buildHarness(DataSource ds, JdbcTemplate jdbc, List<Object> events) {
        @SuppressWarnings("unchecked")
        ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
        when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());
        @SuppressWarnings("unchecked")
        ObjectProvider<PlatformTransactionManager> txProvider = mock(ObjectProvider.class);
        when(txProvider.getIfAvailable()).thenReturn(new DataSourceTransactionManager(ds));

        AuditService auditService = mock(AuditService.class);
        doAnswer(inv -> {
            AuditEvent ev = inv.getArgument(0);
            jdbc.update(
                    "INSERT INTO audit_logs (id, sc_id, action, entity_type, entity_id) VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID(), ev.scId(), ev.action().name(), ev.entityType(), ev.entityId());
            return null;
        }).when(auditService).record(any(AuditEvent.class));

        ApplicationEventPublisher publisher = events::add;
        JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(jdbcProvider);
        JdbcTemplateApplyRepository applyRepo = new JdbcTemplateApplyRepository(jdbcProvider);
        TemplateApplyService applyService = new TemplateApplyService(tplRepo, applyRepo, auditService, clockProvider, txProvider);
        ProcessTemplateService templateService = new ProcessTemplateService(tplRepo, auditService, clockProvider);

        JdbcOrderRepository orderRepo = new JdbcOrderRepository(jdbcProvider);
        OrderProductResolver resolver = new OrderProductResolver(orderRepo, auditService);
        PurchaseOrderService poService = new PurchaseOrderService(orderRepo, auditService, clockProvider);
        SizeCardService scService = new SizeCardService(orderRepo, resolver, auditService, publisher, clockProvider);
        SizeCardProductService productService = new SizeCardProductService(orderRepo, resolver, auditService, clockProvider);
        ProductTemplateSelectionService selectionService = new ProductTemplateSelectionService(
                orderRepo, templateService, templateService, auditService, clockProvider);

        return new Harness(templateService, applyService, poService, scService, productService, selectionService);
    }

    private static void setUser(UUID userId, String role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private record Fixture(
            UUID userId,
            UUID scId,
            UUID scProdId,
            UUID tpl1Id,
            long tpl1Version,
            String tpl1Name,
            UUID tpl2Id,
            UUID op1,
            UUID op2) {
    }

    private record Harness(
            ProcessTemplateService templateService,
            TemplateApplyService applyService,
            PurchaseOrderService poService,
            SizeCardService scService,
            SizeCardProductService productService,
            ProductTemplateSelectionService selectionService) {
    }
}
