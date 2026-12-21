package com.velan.production.order.api;

import com.velan.production.engineering.api.ProcessTemplateCreateRequest;
import com.velan.production.engineering.api.ProcessTemplateDetailResponse;
import com.velan.production.engineering.api.ProcessTemplateVersionRequest;
import com.velan.production.engineering.internal.application.ProcessTemplateService;
import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.order.internal.application.OrderProductResolver;
import com.velan.production.order.internal.application.ProductTemplateSelectionService;
import com.velan.production.order.internal.application.PurchaseOrderService;
import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderVolumeAndLatencyTests {

        @Test
        void volume100SizeCardsBy8ProductsAndEndpointLatenciesOnNeon() throws Exception {
                var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
                DatabaseTestSupport.withMigratedSchema(cfg, "velan_16_6_vol", (conn, schema) -> {
                        DataSource rawDs = DatabaseTestSupport.getSharedDataSource(cfg, schema);
                        AtomicInteger sqlCount = new AtomicInteger();
                        DataSource countingDs = countingDataSource(rawDs, sqlCount);
                        JdbcTemplate jdbc = new JdbcTemplate(countingDs);
                        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(rawDs));

                        UUID deptId = UUID.randomUUID();
                        UUID secId = UUID.randomUUID();
                        UUID userId = UUID.randomUUID();
                        UUID paramId = UUID.randomUUID();
                        UUID op1 = UUID.randomUUID();

                        try (Statement st = conn.createStatement()) {
                                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId
                                                + "', 'DVOL', 'Dept Vol')");
                                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId
                                                + "', 'SVOL', 'Sec Vol')");
                                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                                                + "VALUES ('" + userId + "', 'PM Vol', 'pm_vol', 'hash', 'EMP-VOL', '"
                                                + deptId + "')");
                                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, active) "
                                                + "VALUES ('" + paramId
                                                + "', 'PVOL', 'OD', 'STATIC', 'NUMERIC', 'mm', 10.0, TRUE)");
                                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                                                + "VALUES ('" + op1 + "', 'OPVOL-1', 'Turn', '" + secId
                                                + "', 'IN_HOUSE', TRUE)");
                                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                                                + "VALUES ('" + UUID.randomUUID() + "', '" + op1 + "', '" + paramId
                                                + "', 1)");
                                for (int p = 1; p <= 16; p++) {
                                        st.execute("INSERT INTO products (id, name, active) VALUES ('"
                                                        + UUID.randomUUID() + "', 'VolProd-" + p + "', TRUE)");
                                }
                        }

                        setUser(userId, "PM");
                        try {
                                @SuppressWarnings("unchecked")
                                ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
                                when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
                                @SuppressWarnings("unchecked")
                                ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
                                when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());

                                AuditService auditService = mock(AuditService.class);
                                JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(jdbcProvider);
                                ProcessTemplateService tplService = new ProcessTemplateService(tplRepo, auditService,
                                                clockProvider);
                                ProcessTemplateDetailResponse tpl = tplService.create(
                                                new ProcessTemplateCreateRequest("TPL-VOL", "Vol Tpl", null,
                                                                List.of(op1)));
                                tpl = tplService.activate(tpl.id(), new ProcessTemplateVersionRequest(tpl.version()));
                                UUID tplId = tpl.id();

                                JdbcOrderRepository orderRepo = new JdbcOrderRepository(jdbcProvider);
                                OrderProductResolver resolver = new OrderProductResolver(orderRepo, auditService);
                                PurchaseOrderService poService = new PurchaseOrderService(orderRepo, auditService,
                                                clockProvider);
                                SizeCardService scService = new SizeCardService(
                                                orderRepo, resolver, auditService,
                                                mock(ApplicationEventPublisher.class), clockProvider);
                                ProductTemplateSelectionService selectionService = new ProductTemplateSelectionService(
                                                orderRepo, tplService, tplService, auditService, clockProvider);

                                PurchaseOrderDetailResponse po = poService
                                                .createManual(new CreatePurchaseOrderRequest("PO-VOL-1"));
                                List<SizeCardProductLineRequest> lines = new ArrayList<>(16);
                                for (int p = 1; p <= 16; p++) {
                                        lines.add(new SizeCardProductLineRequest("VolProd-" + p, 10));
                                }

                                // 1. Create 100 Size Cards x 16 products each
                                List<Long> createMs = new ArrayList<>(100);
                                List<UUID> scIds = new ArrayList<>(100);
                                long tStartAll = System.nanoTime();
                                for (int i = 1; i <= 100; i++) {
                                        String scNum = "SC-VOL-" + i;
                                        long t0 = System.nanoTime();
                                        SizeCardDetailResponse created = tx.execute(s -> scService.createManual(
                                                        new CreateSizeCardRequest(scNum, po.id(), lines, false)));
                                        createMs.add((System.nanoTime() - t0) / 1_000_000L);
                                        scIds.add(created.id());
                                }
                                long totalCreateMs = (System.nanoTime() - tStartAll) / 1_000_000L;

                                // 2. Measure PO detail, SC list, SC detail, start-readiness, template select,
                                // start, cancel
                                sqlCount.set(0);
                                long tPoDetail0 = System.nanoTime();
                                PurchaseOrderDetailResponse poDet = poService.getDetail(po.id());
                                long poDetailMs = (System.nanoTime() - tPoDetail0) / 1_000_000L;
                                int poDetailSql = sqlCount.get();
                                assertEquals(100, poDet.sizeCards().size());

                                sqlCount.set(0);
                                long tScList0 = System.nanoTime();
                                PageQuery.PageResult<SizeCardSummaryResponse> scPage = scService.list(0, 20, null, null,
                                                po.id(), null, null);
                                long scListMs = (System.nanoTime() - tScList0) / 1_000_000L;
                                int scListSql = sqlCount.get();
                                assertEquals(100, scPage.totalElements());
                                assertEquals(2, scListSql);

                                UUID targetScId = scIds.getFirst();
                                sqlCount.set(0);
                                long tScDet0 = System.nanoTime();
                                SizeCardDetailResponse scDet = scService.getDetail(targetScId);
                                long scDetMs = (System.nanoTime() - tScDet0) / 1_000_000L;
                                int scDetSql = sqlCount.get();
                                assertEquals(16, scDet.products().size());

                                // Select template for all 16 products on targetScId, measuring first one
                                long selectOneMs = 0L;
                                for (int i = 0; i < scDet.products().size(); i++) {
                                        SizeCardProductResponse sp = scDet.products().get(i);
                                        long t0 = System.nanoTime();
                                        tx.executeWithoutResult(s -> selectionService.selectTemplate(
                                                        targetScId, sp.id(),
                                                        new SelectProductTemplateRequest(tplId, sp.version())));
                                        long elapsed = (System.nanoTime() - t0) / 1_000_000L;
                                        if (i == 0) {
                                                selectOneMs = elapsed;
                                        }
                                }

                                jdbc.update("UPDATE sc_products SET design_confirmed = TRUE WHERE sc_id = ?",
                                                targetScId);
                                jdbc.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                                                + "SELECT gen_random_uuid(), id, sc_id, 'ISSUED', 'MANUAL' FROM sc_products WHERE sc_id = ? "
                                                + "ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'",
                                                targetScId);

                                sqlCount.set(0);
                                long tReady0 = System.nanoTime();
                                SizeCardStartReadinessResponse readiness = scService.getStartReadiness(targetScId);
                                long readyMs = (System.nanoTime() - tReady0) / 1_000_000L;
                                int readySql = sqlCount.get();
                                assertTrue(readiness.ready());

                                long tStart0 = System.nanoTime();
                                tx.executeWithoutResult(s -> scService.startProduction(targetScId,
                                                new SizeCardStartRequest(0L)));
                                long startMs = (System.nanoTime() - tStart0) / 1_000_000L;

                                long tCancel0 = System.nanoTime();
                                tx.executeWithoutResult(s -> scService.cancel(
                                                targetScId, new CancelRecordRequest("Volume test cancel reason", 1L)));
                                long cancelMs = (System.nanoTime() - tCancel0) / 1_000_000L;

                                Collections.sort(createMs);
                                long createP50 = createMs.get(49);
                                long createP95 = createMs.get(94);

                                System.out.println("=== PHASE 16.6 VOLUME REPORT ===");
                                System.out.println("100x SC(16 products) totalMs=" + totalCreateMs
                                                + " p50Ms=" + createP50 + " p95Ms=" + createP95);
                                System.out.println("PO detail: ms=" + poDetailMs + " sql=" + poDetailSql);
                                System.out.println("SC list(20): ms=" + scListMs + " sql=" + scListSql);
                                System.out.println("SC detail(16 prod): ms=" + scDetMs + " sql=" + scDetSql);
                                System.out.println("Start readiness(16 prod): ms=" + readyMs + " sql=" + readySql);
                                System.out.println("Template select(1 prod): ms=" + selectOneMs);
                                System.out.println("Start SC(16 prod): ms=" + startMs);
                                System.out.println("Cancel SC: ms=" + cancelMs);

                                assertTrue(poDetailSql <= 3);
                                assertTrue(scListSql == 2);
                                assertTrue(scDetSql <= 3);
                                assertTrue(readySql <= 4);
                        } finally {
                                SecurityContextHolder.clearContext();
                        }
                });
        }

        private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
                return (DataSource) Proxy.newProxyInstance(
                                DataSource.class.getClassLoader(),
                                new Class<?>[] { DataSource.class },
                                (proxy, method, args) -> {
                                        Object res = method.invoke(delegate, args);
                                        if ("getConnection".equals(method.getName()) && res instanceof Connection c) {
                                                return Proxy.newProxyInstance(
                                                                Connection.class.getClassLoader(),
                                                                new Class<?>[] { Connection.class },
                                                                (cp, cm, ca) -> {
                                                                        if ("prepareStatement".equals(cm.getName())
                                                                                        || "createStatement".equals(
                                                                                                        cm.getName())) {
                                                                                counter.incrementAndGet();
                                                                        }
                                                                        return cm.invoke(c, ca);
                                                                });
                                        }
                                        return res;
                                });
        }

        private static void setUser(UUID userId, String role) {
                AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
                SecurityContextHolder.getContext().setAuthentication(
                                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        }
}
