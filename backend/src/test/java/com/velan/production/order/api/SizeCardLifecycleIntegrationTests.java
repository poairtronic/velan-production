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
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SizeCardLifecycleIntegrationTests {

    @Test
    void startGateReadinessEventAndCancelRulesWorkOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_sc_16_5", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID paramId = UUID.randomUUID();
            UUID opActive = UUID.randomUUID();
            UUID opToDeactivate = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D165', 'Dept 165')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'S165', 'Sec 165')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM Admin', 'pm165', 'hash', 'EMP-165', '" + deptId + "')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, active) "
                        + "VALUES ('" + paramId + "', 'P165', 'OD', 'STATIC', 'NUMERIC', 'mm', 10.0, TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + opActive + "', 'OP165-1', 'Turning', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + opToDeactivate + "', 'OP165-2', 'Grinding', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + opActive + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + opToDeactivate + "', '" + paramId + "', 1)");
            }

            setAuthenticatedUser(userId, "PM");
            try {
                List<Object> publishedEvents = new ArrayList<>();
                Harness h = buildHarness(ds, jdbc, publishedEvents);

                // Create templates
                ProcessTemplateDetailResponse tplGood = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-165-G", "Good Tpl", null, List.of(opActive)));
                tplGood = h.templateService().activate(tplGood.id(), new ProcessTemplateVersionRequest(tplGood.version()));

                ProcessTemplateDetailResponse tplToDeactivate = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-165-D", "Deact Tpl", null, List.of(opActive)));
                tplToDeactivate = h.templateService().activate(tplToDeactivate.id(), new ProcessTemplateVersionRequest(tplToDeactivate.version()));

                ProcessTemplateDetailResponse tplOpDeact = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-165-F", "Flag Tpl", null, List.of(opToDeactivate)));
                tplOpDeact = h.templateService().activate(tplOpDeact.id(), new ProcessTemplateVersionRequest(tplOpDeact.version()));

                // 1. Create PO & SC with 0 products -> start-readiness false, start 422
                PurchaseOrderDetailResponse po = h.poService().createManual(new CreatePurchaseOrderRequest("PO-165-1"));
                SizeCardDetailResponse sc = tx.execute(s -> h.scService().createManual(
                        new CreateSizeCardRequest("SC-165-1", po.id(), List.of(), false)));
                SizeCardStartReadinessResponse r0 = h.scService().getStartReadiness(sc.id());
                assertFalse(r0.ready());
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.scService().startProduction(sc.id(), new SizeCardStartRequest(0L))));

                // 2. Add product without template -> readiness false, start 422
                SizeCardProductResponse prod1 = tx.execute(s -> h.productService().addProduct(
                        sc.id(), new AddSizeCardProductRequest("APG-165", 10, true)));
                SizeCardStartReadinessResponse r1 = h.scService().getStartReadiness(sc.id());
                assertFalse(r1.ready());
                assertFalse(r1.products().getFirst().ready());
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.scService().startProduction(sc.id(), new SizeCardStartRequest(0L))));

                // 3. Select tplOpDeact then deactivate opToDeactivate -> frozen step has inactive op -> start 422
                UUID tplOpDeactId = tplOpDeact.id();
                tx.executeWithoutResult(s -> h.selectionService().selectTemplate(
                        sc.id(), prod1.id(), new SelectProductTemplateRequest(tplOpDeactId, 0L)));
                try (Statement st = conn.createStatement()) {
                    st.execute("UPDATE operations SET active = FALSE WHERE id = '" + opToDeactivate + "'");
                }
                SizeCardStartReadinessResponse r2 = h.scService().getStartReadiness(sc.id());
                assertFalse(r2.ready());
                assertTrue(r2.products().getFirst().reasons().getFirst().contains("OP165-2"));
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.scService().startProduction(sc.id(), new SizeCardStartRequest(0L))));

                // 4. Switch to tplToDeactivate, then deactivate that template -> frozen copy independent -> start SUCCEEDS
                UUID tplDeactId = tplToDeactivate.id();
                tx.executeWithoutResult(s -> h.selectionService().selectTemplate(
                        sc.id(), prod1.id(), new SelectProductTemplateRequest(tplDeactId, 1L)));
                h.templateService().deactivate(tplDeactId, new ProcessTemplateVersionRequest(tplToDeactivate.version()));

                jdbc.update("UPDATE sc_products SET design_confirmed = TRUE WHERE sc_id = ?", sc.id());
                jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                        + "VALUES (?, ?, ?, 'ISSUED', 'MANUAL') ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'",
                        UUID.randomUUID(), prod1.id(), sc.id());

                // Stale version on start -> 409
                assertThrows(ConflictException.class, () -> tx.execute(s ->
                        h.scService().startProduction(sc.id(), new SizeCardStartRequest(99L))));

                SizeCardStartReadinessResponse r3 = h.scService().getStartReadiness(sc.id());
                assertTrue(r3.ready());

                SizeCardDetailResponse started = tx.execute(s ->
                        h.scService().startProduction(sc.id(), new SizeCardStartRequest(0L)));
                assertEquals(ScStatus.ACTIVE, started.status());
                assertEquals(1L, started.version());
                assertEquals(10, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, sc.id()));
                assertEquals(1, publishedEvents.size());
                assertTrue(publishedEvents.getFirst() instanceof SizeCardStarted ev && ev.scId().equals(sc.id()));

                // Wrong status (already ACTIVE) -> 422
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.scService().startProduction(sc.id(), new SizeCardStartRequest(1L))));

                // 5. PO cancel blocked while non-cancelled SC exists (no cascade)
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.poService().cancel(po.id(), new CancelRecordRequest("Customer cancelled order", 0L))));
                assertEquals(ScStatus.ACTIVE, h.scService().getDetail(sc.id()).status());

                // 6. SC cancel: reason <= 10 chars rejected (400); started operation present still allows Admin cancel
                UUID pieceId = UUID.randomUUID();
                UUID stepId = jdbc.queryForObject(
                        "SELECT id FROM sc_product_template_steps WHERE sc_product_id = ? AND node_type = 'OPERATION' LIMIT 1",
                        UUID.class, prod1.id());
                try (Statement st = conn.createStatement()) {
                    st.execute("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                            + "VALUES ('" + pieceId + "', '" + sc.id() + "', '" + prod1.id() + "', 999, 'SC-165-001', 'IN_PRODUCTION')");
                    st.execute("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + sc.id() + "', '" + pieceId + "', '" + stepId + "', 1, 'OPENED')");
                }
                assertThrows(ValidationException.class, () -> tx.execute(s ->
                        h.scService().cancel(sc.id(), new CancelRecordRequest("1234567890", 1L))));
                assertThrows(ConflictException.class, () -> tx.execute(s ->
                        h.scService().cancel(sc.id(), new CancelRecordRequest("12345678901", 99L))));

                SizeCardDetailResponse cancelledSc = tx.execute(s ->
                        h.scService().cancel(sc.id(), new CancelRecordRequest("12345678901", 1L)));
                assertEquals(ScStatus.CANCELLED, cancelledSc.status());
                assertEquals("12345678901", cancelledSc.cancelReason());
                assertNotNull(cancelledSc.cancelledBy());
                assertNotNull(cancelledSc.cancelledAt());

                // Already CANCELLED -> 422; read-only everywhere
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.scService().cancel(sc.id(), new CancelRecordRequest("Another reason", 2L))));
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.productService().addProduct(sc.id(), new AddSizeCardProductRequest("Blocked", 5, true))));
                UUID tplGoodId = tplGood.id();
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(sc.id(), prod1.id(), new SelectProductTemplateRequest(tplGoodId, 2L))));

                // 7. Cancelling SC frees slot in 100-SC cap, and PO cancel now succeeds!
                PurchaseOrderDetailResponse cancelledPo = tx.execute(s ->
                        h.poService().cancel(po.id(), new CancelRecordRequest("All SCs cancelled now", 0L)));
                assertEquals(PurchaseOrderStatus.CANCELLED, cancelledPo.status());
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.poService().cancel(po.id(), new CancelRecordRequest("Already cancelled", 1L))));
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.scService().createManual(new CreateSizeCardRequest("SC-AFTER-CANCEL", po.id(), List.of(), false))));

                // 8. Cancel at DRAFT_INTAKE also works
                PurchaseOrderDetailResponse po2 = h.poService().createManual(new CreatePurchaseOrderRequest("PO-165-2"));
                SizeCardDetailResponse scDraft = tx.execute(s -> h.scService().createManual(
                        new CreateSizeCardRequest("SC-165-DRF", po2.id(), List.of(), false)));
                SizeCardDetailResponse scDraftCancelled = tx.execute(s ->
                        h.scService().cancel(scDraft.id(), new CancelRecordRequest("Draft cancelled by Admin", 0L)));
                assertEquals(ScStatus.CANCELLED, scDraftCancelled.status());

                // 9. Verify STATUS_CHANGE and CANCELLATION audit rows
                Integer statusAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'STATUS_CHANGE' AND sc_id = ?",
                        Integer.class, sc.id());
                Integer cancelAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'CANCELLATION'",
                        Integer.class);
                assertEquals(1, statusAudits);
                assertEquals(3, cancelAudits);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    @Test
    void concurrentStartSelectionAndApplySerializeWithoutDeadlock() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_sc_16_5_race", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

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
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DR165', 'Dept R165')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'SR165', 'Sec R165')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM Race', 'pm_r165', 'hash', 'EMP-R165', '" + deptId + "')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, active) "
                        + "VALUES ('" + paramId + "', 'PR165', 'Len', 'STATIC', 'NUMERIC', 'mm', 10.0, TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op1 + "', 'OPR165-1', 'Turn', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op2 + "', 'OPR165-2', 'Mill', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op1 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op2 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodId + "', 'Race 165', TRUE)");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-R165', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-R165', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdId + "', '" + scId + "', '" + prodId + "', 5)");
            }

            setAuthenticatedUser(userId, "PM");
            try {
                Harness h = buildHarness(ds, jdbc, new ArrayList<>());
                ProcessTemplateDetailResponse tpl1 = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-R165-1", "Race 1", null, List.of(op1)));
                tpl1 = h.templateService().activate(tpl1.id(), new ProcessTemplateVersionRequest(tpl1.version()));
                ProcessTemplateDetailResponse tpl2 = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-R165-2", "Race 2", null, List.of(op1, op2)));
                tpl2 = h.templateService().activate(tpl2.id(), new ProcessTemplateVersionRequest(tpl2.version()));

                UUID tpl1Id = tpl1.id();
                long tpl1Version = tpl1.version();
                UUID tpl2Id = tpl2.id();
                tx.executeWithoutResult(s -> h.selectionService().selectTemplate(
                        scId, scProdId, new SelectProductTemplateRequest(tpl1Id, 0L)));
                jdbc.update("UPDATE sc_products SET design_confirmed = TRUE WHERE sc_id = ?", scId);
                jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                        + "VALUES (?, ?, ?, 'ISSUED', 'MANUAL') ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'",
                        UUID.randomUUID(), scProdId, scId);

                List<UUID> proposedOps = List.of(op1, op2);
                TemplateApplyPreviewResponse preview = h.applyService().preview(
                        tpl1Id, new TemplateApplyPreviewRequest(tpl1Version, proposedOps));

                ExecutorService pool = Executors.newFixedThreadPool(3);
                try {
                    CountDownLatch latch = new CountDownLatch(1);
                    Future<?> fStart = pool.submit(() -> {
                        latch.await();
                        setAuthenticatedUser(userId, "PM");
                        try {
                            tx.executeWithoutResult(s -> h.scService().startProduction(scId, new SizeCardStartRequest(0L)));
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                        return null;
                    });
                    Future<?> fSelect = pool.submit(() -> {
                        latch.await();
                        setAuthenticatedUser(userId, "DESIGNER");
                        try {
                            tx.executeWithoutResult(s -> h.selectionService().selectTemplate(
                                    scId, scProdId, new SelectProductTemplateRequest(tpl2Id, 1L)));
                        } catch (BusinessRuleException expectedWhenStartWinsFirst) {
                            // Serialized cleanly: start committed first and generated pieces, blocking selectTemplate
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                        return null;
                    });
                    Future<?> fApply = pool.submit(() -> {
                        latch.await();
                        setAuthenticatedUser(userId, "PM");
                        try {
                            h.applyService().saveWithApply(tpl1Id, new TemplateApplySaveRequest(
                                    tpl1Version, "Race 1", null, proposedOps, true, preview.previewToken()));
                        } catch (ConflictException expectedWhenSelectionWinsFirst) {
                            // Serialized cleanly: selection committed first so apply preview became stale (409)
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                        return null;
                    });
                    latch.countDown();
                    fStart.get();
                    fSelect.get();
                    fApply.get();
                } finally {
                    pool.shutdownNow();
                }

                assertEquals(ScStatus.ACTIVE, h.scService().getDetail(scId).status());
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private static Harness buildHarness(DataSource ds, JdbcTemplate jdbc, List<Object> publishedEvents) {
        @SuppressWarnings("unchecked")
        ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
        when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());

        AuditService auditService = mock(AuditService.class);
        doAnswer(inv -> {
            AuditEvent ev = inv.getArgument(0);
            jdbc.update(
                    "INSERT INTO audit_logs (id, sc_id, action, entity_type, entity_id) VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID(), ev.scId(), ev.action().name(), ev.entityType(), ev.entityId());
            return null;
        }).when(auditService).record(any(AuditEvent.class));

        ApplicationEventPublisher publisher = publishedEvents::add;

        JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(jdbcProvider);
        JdbcTemplateApplyRepository applyRepo = new JdbcTemplateApplyRepository(jdbcProvider);
        @SuppressWarnings("unchecked")
        ObjectProvider<PlatformTransactionManager> txProvider = mock(ObjectProvider.class);
        when(txProvider.getIfAvailable()).thenReturn(new DataSourceTransactionManager(ds));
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

    private static void setAuthenticatedUser(UUID userId, String role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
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
