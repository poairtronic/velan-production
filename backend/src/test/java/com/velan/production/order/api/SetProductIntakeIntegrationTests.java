package com.velan.production.order.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.order.internal.application.OrderProductResolver;
import com.velan.production.order.internal.application.PurchaseOrderService;
import com.velan.production.order.internal.application.SetProductSplitter;
import com.velan.production.order.internal.application.SizeCardProductService;
import com.velan.production.order.internal.application.SizeCardService;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

class SetProductIntakeIntegrationTests {

    @Test
    void manualCreateAndAddWithSetFlagSplitAtomicallyAndEnforce422RulesOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_set_intake", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            UUID deptId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DSET', 'Dept Set')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM Set', 'pm_set', 'hash', 'EMP-SET', '" + deptId + "')");
            }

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

            JdbcOrderRepository repo = new JdbcOrderRepository(jdbcProvider);
            OrderProductResolver resolver = new OrderProductResolver(repo, auditService);
            SetProductSplitter splitter = new SetProductSplitter();
            PurchaseOrderService poService = new PurchaseOrderService(repo, auditService, clockProvider);
            SizeCardService scService = new SizeCardService(
                    repo, resolver, splitter, auditService, mock(ApplicationEventPublisher.class), clockProvider);
            SizeCardProductService productService = new SizeCardProductService(
                    repo, resolver, splitter, auditService, clockProvider);

            AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-SET", List.of("PM"), false);
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(principal, null, List.of()));
            try {
                PurchaseOrderDetailResponse po = tx.execute(s -> poService.createManual(new CreatePurchaseOrderRequest("PO-SET-1")));

                // Unmatched derived names listed when confirmCreateNew=false
                BusinessRuleException confirmEx = assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        scService.createManual(new CreateSizeCardRequest(
                                "SC-SET-1",
                                po.id(),
                                List.of(new SizeCardProductLineRequest("SRG Ring", 100, true)),
                                false))));
                assertTrue(confirmEx.getMessage().contains("SRG Ring hm")
                        && confirmEx.getMessage().contains("SRG Ring lm"));

                // Create with set=true + confirmCreateNew=true -> creates hm (50) and lm (50)
                SizeCardDetailResponse sc = tx.execute(s -> scService.createManual(new CreateSizeCardRequest(
                        "SC-SET-1",
                        po.id(),
                        List.of(
                                new SizeCardProductLineRequest("APG Body", 50, false),
                                new SizeCardProductLineRequest("SRG Ring", 100, true)),
                        true)));
                assertEquals(3, sc.products().size());
                assertTrue(sc.products().stream().anyMatch(p -> "SRG Ring hm".equals(p.productName()) && p.quantity() == 50));
                assertTrue(sc.products().stream().anyMatch(p -> "SRG Ring lm".equals(p.productName()) && p.quantity() == 50));

                // Odd total -> 422
                assertThrows(BusinessRuleException.class, () -> tx.execute(s -> productService.addProduct(
                        sc.id(), new AddSizeCardProductRequest("SPG Valve", 101, true, true))));

                // Name ending in hm/lm with set=true -> 422
                assertThrows(BusinessRuleException.class, () -> tx.execute(s -> productService.addProduct(
                        sc.id(), new AddSizeCardProductRequest("SD Body hm", 10, true, true))));

                // Plain add returns pairedProduct == null
                SizeCardProductResponse plainAdded = tx.execute(s -> productService.addProduct(
                        sc.id(), new AddSizeCardProductRequest("VBM Cover", 20, true, false)));
                assertEquals("VBM Cover", plainAdded.productName());
                assertNull(plainAdded.pairedProduct());

                // Set add returns hm as primary and lm in pairedProduct
                SizeCardProductResponse setAdded = tx.execute(s -> productService.addProduct(
                        sc.id(), new AddSizeCardProductRequest("SD Seal", 40, true, true)));
                assertEquals("SD Seal hm", setAdded.productName());
                assertEquals(20, setAdded.quantity());
                assertNotNull(setAdded.pairedProduct());
                assertEquals("SD Seal lm", setAdded.pairedProduct().productName());
                assertEquals(20, setAdded.pairedProduct().quantity());

                // Audit rows exist for both halves
                Integer productAuditCount = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE sc_id = ? AND entity_type = 'size_card_product' AND action = 'CREATE'",
                        Integer.class, sc.id());
                assertEquals(6, productAuditCount);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }
}
