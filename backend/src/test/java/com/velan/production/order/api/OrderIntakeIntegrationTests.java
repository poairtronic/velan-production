package com.velan.production.order.api;

import com.velan.production.order.internal.application.OrderProductResolver;
import com.velan.production.order.internal.application.PurchaseOrderService;
import com.velan.production.order.internal.application.SizeCardProductService;
import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.order.internal.domain.IntakeSource;
import com.velan.production.order.internal.domain.PurchaseOrderStatus;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.lang.reflect.Proxy;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderIntakeIntegrationTests {

    @Test
    void fullIntakeEditRulesProductMatchingAuditAndQueryCountsWorkOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_order_16_3", (conn, schema) -> {
            DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            AtomicInteger sqlCount = new AtomicInteger();
            DataSource countingDs = countingDataSource(rawDs, sqlCount);
            JdbcTemplate jdbc = new JdbcTemplate(countingDs);

            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID inactiveProdId = UUID.randomUUID();
            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D1', 'Dept 1')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM User', 'pm_16_3', 'hash', 'EMP-163', '" + deptId + "')");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + inactiveProdId + "', 'Old Valve', FALSE)");
            }

            setAuthenticatedUser(userId, "PM");
            try {
                Services svc = buildServices(jdbc);
                TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(rawDs));

                // 1. Create PO + duplicate check (case/space insensitive)
                PurchaseOrderDetailResponse po = svc.poService().createManual(new CreatePurchaseOrderRequest("  PO-163-01 "));
                assertEquals("PO-163-01", po.poNumber());
                assertEquals(PurchaseOrderStatus.ACTIVE, po.status());
                assertThrows(ConflictException.class,
                        () -> svc.poService().createManual(new CreatePurchaseOrderRequest("po-163-01")));

                // 2. Create SC with unmatched products -> confirmCreateNew=false fails atomically listing ALL unmatched names
                BusinessRuleException unmatchedEx = assertThrows(BusinessRuleException.class,
                        () -> tx.execute(s -> svc.scService().createManual(new CreateSizeCardRequest(
                                "SC-163-01",
                                po.id(),
                                List.of(
                                        new SizeCardProductLineRequest("APG Gate Valve", 10),
                                        new SizeCardProductLineRequest("Check Valve Z", 1)),
                                false))));
                assertTrue(unmatchedEx.getMessage().contains("APG Gate Valve")
                        && unmatchedEx.getMessage().contains("Check Valve Z"),
                        "Expected unmatched list to include both names, got: " + unmatchedEx.getMessage());

                // Inactive product match -> 409 (rolled back atomically)
                assertThrows(ConflictException.class, () -> tx.execute(s -> svc.scService().createManual(new CreateSizeCardRequest(
                        "SC-163-01",
                        po.id(),
                        List.of(new SizeCardProductLineRequest("old  valve", 10)),
                        true))));

                // Create SC with confirmCreateNew=true (and quantity bounds 1 and 150) -> creates products + SC + product lines
                SizeCardDetailResponse sc = tx.execute(s -> svc.scService().createManual(new CreateSizeCardRequest(
                        "SC-163-01",
                        po.id(),
                        List.of(
                                new SizeCardProductLineRequest("APG Gate Valve", 1),
                                new SizeCardProductLineRequest("Max Qty Valve", 150)),
                        true)));
                assertEquals(ScStatus.DRAFT_INTAKE, sc.status());
                assertEquals(2, sc.products().size());
                assertEquals(java.util.Set.of(1, 150), sc.products().stream()
                        .map(SizeCardProductResponse::quantity)
                        .collect(java.util.stream.Collectors.toSet()));

                // Duplicate SC number (case/space) -> 409
                assertThrows(ConflictException.class, () -> svc.scService().createManual(new CreateSizeCardRequest(
                        " sc-163-01 ", po.id(), List.of(), false)));

                // 3. Resolve product ignoring case and tabs/spaces
                ProductResolveResponse resolved = svc.productService().resolveProduct(" apg\tgate  valve ");
                assertTrue(resolved.found());
                assertTrue(resolved.active());
                assertEquals("APG Gate Valve", resolved.name());

                // 4. Add, update (with version), duplicate product check, stale version check
                SizeCardProductResponse added = svc.productService().addProduct(
                        sc.id(), new AddSizeCardProductRequest("SRG Body", 25, true));
                assertEquals(0L, added.version());

                // Same product twice on one SC -> 409
                assertThrows(ConflictException.class, () -> svc.productService().addProduct(
                        sc.id(), new AddSizeCardProductRequest("apg gatevalve", 5, false)));

                // Stale version on update -> 409
                assertThrows(ConflictException.class, () -> svc.productService().updateProduct(
                        sc.id(), added.id(), new UpdateSizeCardProductRequest("SRG Body", 30, 99L, false)));

                SizeCardProductResponse updated = svc.productService().updateProduct(
                        sc.id(), added.id(), new UpdateSizeCardProductRequest("SRG Body", 30, 0L, false));
                assertEquals(1L, updated.version());
                assertEquals(30, updated.quantity());

                // 5. Transition SC to ACTIVE (no pieces yet) -> delete product that has template snapshot steps!
                UUID tplId = UUID.randomUUID();
                UUID secId = UUID.randomUUID();
                UUID opId = UUID.randomUUID();
                UUID snapStepId = UUID.randomUUID();
                try (Statement st = conn.createStatement()) {
                    st.execute("UPDATE sc_headers SET status = 'ACTIVE' WHERE id = '" + sc.id() + "'");
                    st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'SEC163', 'Sec 163')");
                    st.execute("INSERT INTO operations (id, code, name, section_id, kind) "
                            + "VALUES ('" + opId + "', 'OP163', 'Op 163', '" + secId + "', 'IN_HOUSE')");
                    st.execute("INSERT INTO process_templates (id, code, name, status, active) "
                            + "VALUES ('" + tplId + "', 'TPL163', 'Tpl 163', 'ACTIVE', TRUE)");
                    st.execute("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                            + "VALUES ('" + snapStepId + "', '" + sc.id() + "', '" + updated.id() + "', '" + tplId + "', 1, 'OPERATION', '" + opId + "')");
                    st.execute("INSERT INTO sc_product_node_statuses (id, sc_id, sc_product_id, snapshot_step_id, node_status, updated_by) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + sc.id() + "', '" + updated.id() + "', '" + snapStepId + "', 'PENDING', '" + userId + "')");
                }

                // Detail shows selected template summary before delete
                SizeCardDetailResponse activeDetail = svc.scService().getDetail(sc.id());
                SizeCardProductResponse withTpl = activeDetail.products().stream()
                        .filter(p -> p.id().equals(updated.id())).findFirst().orElseThrow();
                assertNotNull(withTpl.selectedTemplate());
                assertEquals(tplId, withTpl.selectedTemplate().templateId());

                // Delete in ACTIVE (0 pieces) with stale version -> 409
                assertThrows(ConflictException.class, () -> svc.productService().deleteProduct(sc.id(), updated.id(), 99L));

                // Delete in ACTIVE (0 pieces) removes sc_product + template steps + node statuses
                svc.productService().deleteProduct(sc.id(), updated.id(), 1L);
                assertEquals(2, svc.scService().getDetail(sc.id()).products().size());
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_template_steps WHERE sc_product_id = ?",
                        Integer.class, updated.id()));
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_node_statuses WHERE sc_product_id = ?",
                        Integer.class, updated.id()));

                // 6. Once a piece row exists on ACTIVE SC, add/update/delete are all blocked
                UUID firstScProdId = sc.products().getFirst().id();
                try (Statement st = conn.createStatement()) {
                    st.execute("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, status) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + sc.id() + "', '" + firstScProdId + "', 'SC-163-01-APG-001', 'AWAITING_MATERIAL')");
                }
                assertThrows(BusinessRuleException.class, () -> svc.productService().addProduct(
                        sc.id(), new AddSizeCardProductRequest("Blocked Prod", 5, true)));
                assertThrows(BusinessRuleException.class, () -> svc.productService().updateProduct(
                        sc.id(), firstScProdId, new UpdateSizeCardProductRequest("APG Gate Valve", 2, 0L, false)));
                assertThrows(BusinessRuleException.class, () -> svc.productService().deleteProduct(
                        sc.id(), firstScProdId, 0L));

                // CANCELLED and ARCHIVED Size Cards are read-only
                UUID cancelledScId = UUID.randomUUID();
                UUID archivedScId = UUID.randomUUID();
                try (Statement st = conn.createStatement()) {
                    st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, cancel_reason, cancelled_by, cancelled_at, created_by) "
                            + "VALUES ('" + cancelledScId + "', 'SC-163-CANC', '" + po.id() + "', 'MANUAL', 'CANCELLED', 'Cancelled for test', '" + userId + "', NOW(), '" + userId + "')");
                    st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                            + "VALUES ('" + archivedScId + "', 'SC-163-ARCH', '" + po.id() + "', 'MANUAL', 'ARCHIVED', '" + userId + "')");
                }
                assertThrows(BusinessRuleException.class, () -> svc.productService().addProduct(
                        cancelledScId, new AddSizeCardProductRequest("APG Gate Valve", 5, false)));
                assertThrows(BusinessRuleException.class, () -> svc.productService().addProduct(
                        archivedScId, new AddSizeCardProductRequest("APG Gate Valve", 5, false)));

                // 7. Verify list query counts (2 queries each: COUNT + SELECT)
                sqlCount.set(0);
                PageQuery.PageResult<PurchaseOrderSummaryResponse> poPage =
                        svc.poService().list(0, 20, null, null, "PO-163");
                assertEquals(1, poPage.totalElements());
                assertEquals(2L, poPage.items().getFirst().sizeCardCount());
                assertEquals(2, sqlCount.get(), "PO list must execute exactly 2 SQL queries");

                sqlCount.set(0);
                PageQuery.PageResult<SizeCardSummaryResponse> scPage =
                        svc.scService().list(0, 20, null, ScStatus.ACTIVE, po.id(), IntakeSource.MANUAL, "SC-163");
                assertEquals(1, scPage.totalElements());
                assertEquals(2, sqlCount.get(), "SC list must execute exactly 2 SQL queries");

                // 8. Verify audit rows written for CREATE, UPDATE, DELETE with entity types
                Integer createAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'CREATE'", Integer.class);
                Integer updateAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'UPDATE' AND entity_type = 'size_card_product'", Integer.class);
                Integer deleteAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'DELETE' AND entity_type = 'size_card_product'", Integer.class);
                assertTrue(createAudits != null && createAudits >= 5);
                assertTrue(updateAudits != null && updateAudits >= 1);
                assertTrue(deleteAudits != null && deleteAudits >= 1);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    @Test
    void concurrentRequestsRespect100SizeCardCapAnd8ProductCap() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_order_caps", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DCAP', 'Dept Cap')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM Cap', 'pm_cap', 'hash', 'EMP-CAP', '" + deptId + "')");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-CAP', 'MANUAL', 'ACTIVE', '" + userId + "')");
                // Seed 98 non-cancelled SCs + 1 SC-PROD-CAP (= 99) + 1 CANCELLED SC (cancelled must NOT count toward 100 cap)
                for (int i = 1; i <= 98; i++) {
                    st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                            + "VALUES ('" + UUID.randomUUID() + "', 'SC-CAP-" + i + "', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                }
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, cancel_reason, cancelled_by, cancelled_at, created_by) "
                        + "VALUES ('" + UUID.randomUUID() + "', 'SC-CAP-CANCELLED', '" + poId + "', 'MANUAL', 'CANCELLED', 'Cancelled earlier reason', '" + userId + "', NOW(), '" + userId + "')");

                // Seed 1 SC with 7 products
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-PROD-CAP', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                for (int i = 1; i <= 7; i++) {
                    UUID prodId = UUID.randomUUID();
                    st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodId + "', 'Prod Cap " + i + "', TRUE)");
                    st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + prodId + "', 5)");
                }
            }

            Services svc = buildServices(jdbc);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                // Race 2 threads to add the 100th non-cancelled Size Card
                CountDownLatch scLatch = new CountDownLatch(1);
                Future<Boolean> f1 = pool.submit(() -> runInTx(tx, userId, scLatch,
                        () -> svc.scService().createManual(new CreateSizeCardRequest("SC-RACE-A", poId, List.of(), false))));
                Future<Boolean> f2 = pool.submit(() -> runInTx(tx, userId, scLatch,
                        () -> svc.scService().createManual(new CreateSizeCardRequest("SC-RACE-B", poId, List.of(), false))));
                scLatch.countDown();
                int scWins = (f1.get() ? 1 : 0) + (f2.get() ? 1 : 0);
                assertEquals(1, scWins, "Exactly 1 concurrent SC create should succeed at 99/100 cap");

                // Race 2 threads to add the 8th product on SC-PROD-CAP
                CountDownLatch prodLatch = new CountDownLatch(1);
                Future<Boolean> p1 = pool.submit(() -> runInTx(tx, userId, prodLatch,
                        () -> svc.productService().addProduct(scId, new AddSizeCardProductRequest("Race Prod A", 10, true))));
                Future<Boolean> p2 = pool.submit(() -> runInTx(tx, userId, prodLatch,
                        () -> svc.productService().addProduct(scId, new AddSizeCardProductRequest("Race Prod B", 10, true))));
                prodLatch.countDown();
                int prodWins = (p1.get() ? 1 : 0) + (p2.get() ? 1 : 0);
                assertEquals(1, prodWins, "Exactly 1 concurrent product add should succeed at 7/8 cap");
            } finally {
                pool.shutdownNow();
            }

            Integer nonCancelledScs = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_headers WHERE po_id = ? AND status <> 'CANCELLED'", Integer.class, poId);
            assertEquals(100, nonCancelledScs);
            Integer prodCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sc_products WHERE sc_id = ?", Integer.class, scId);
            assertEquals(8, prodCount);
        });
    }

    private static boolean runInTx(
            TransactionTemplate tx, UUID userId, CountDownLatch latch, Runnable action) throws Exception {
        latch.await();
        setAuthenticatedUser(userId, "PM");
        try {
            tx.executeWithoutResult(status -> action.run());
            return true;
        } catch (BusinessRuleException ex) {
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static Services buildServices(JdbcTemplate jdbc) {
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());

        AuditService auditService = mock(AuditService.class);
        org.mockito.Mockito.doAnswer(inv -> {
            AuditEvent ev = inv.getArgument(0);
            jdbc.update(
                    "INSERT INTO audit_logs (id, sc_id, action, entity_type, entity_id) VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID(), ev.scId(), ev.action().name(), ev.entityType(), ev.entityId());
            return null;
        }).when(auditService).record(any(AuditEvent.class));

        @SuppressWarnings("unchecked")
        ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
        when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
        JdbcOrderRepository repo = new JdbcOrderRepository(jdbcProvider);
        OrderProductResolver resolver = new OrderProductResolver(repo, auditService);
        return new Services(
                new PurchaseOrderService(repo, auditService, clockProvider),
                new SizeCardService(repo, resolver, auditService, mock(org.springframework.context.ApplicationEventPublisher.class), clockProvider),
                new SizeCardProductService(repo, resolver, auditService, clockProvider));
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(delegate, args);
                    if ("getConnection".equals(method.getName()) && res instanceof java.sql.Connection c) {
                        return Proxy.newProxyInstance(
                                java.sql.Connection.class.getClassLoader(),
                                new Class<?>[]{java.sql.Connection.class},
                                (cp, cm, ca) -> {
                                    if ("prepareStatement".equals(cm.getName()) || "createStatement".equals(cm.getName())) {
                                        counter.incrementAndGet();
                                    }
                                    return cm.invoke(c, ca);
                                });
                    }
                    return res;
                });
    }

    private static void setAuthenticatedUser(UUID userId, String role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private record Services(
            PurchaseOrderService poService,
            SizeCardService scService,
            SizeCardProductService productService) {
    }
}
