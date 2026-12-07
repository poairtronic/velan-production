package com.velan.production.order.internal.application;

import com.velan.production.order.api.CancelRecordRequest;
import com.velan.production.order.api.ConvertSizeCardProductToSetRequest;
import com.velan.production.order.api.SelectProductTemplateRequest;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.api.UpdateProductExtensionRequest;
import com.velan.production.order.api.UpdateSizeCardProductRequest;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PieceGenerationHardeningAndDrillTests {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T val) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(val);
        when(p.getIfAvailable(any())).thenReturn(val);
        return p;
    }

    private record Harness(
            JdbcTemplate jdbc,
            TransactionTemplate tx,
            SizeCardService scService,
            SizeCardProductService scProductService,
            ProductTemplateSelectionService tplSelectionService) {
    }

    private Harness createHarness(DataSource ds) {
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        JdbcOrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbc));
        AuditService auditService = mock(AuditService.class);
        PieceGenerationService pieceGen = new PieceGenerationService(orderRepo, auditService);
        OrderProductResolver resolver = new OrderProductResolver(orderRepo, auditService);
        SizeCardService scService = new SizeCardService(
                orderRepo, resolver, new SetProductSplitter(), pieceGen,
                auditService, mock(ApplicationEventPublisher.class), providerOf(Clock.systemUTC()));
        SizeCardProductService scProductService = new SizeCardProductService(
                orderRepo, resolver, new SetProductSplitter(), auditService, providerOf(Clock.systemUTC()));
        ProductTemplateSelectionService tplSelectionService = new ProductTemplateSelectionService(
                orderRepo, null, null, auditService, providerOf(Clock.systemUTC()));
        return new Harness(jdbc, tx, scService, scProductService, tplSelectionService);
    }

    private record SeededSc(UUID userId, UUID poId, UUID scId, UUID scProdId, UUID prodId, String prodName, UUID tplId) {
    }

    private SeededSc seedDraftSc(Harness h, String suffix, int qty) {
        UUID deptId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID op1Id = UUID.randomUUID();
        UUID op2Id = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        UUID prodId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID scId = UUID.randomUUID();
        UUID scProdId = UUID.randomUUID();
        String prodName = "Part-" + suffix;

        h.tx().executeWithoutResult(status -> {
            h.jdbc().update("INSERT INTO departments (id, code, name) VALUES (?, ?, ?)",
                    deptId, "D-" + suffix, "Dept " + suffix);
            h.jdbc().update("INSERT INTO sections (id, code, name) VALUES (?, ?, ?)",
                    secId, "S-" + suffix, "Sec " + suffix);
            h.jdbc().update(
                    "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                            + "VALUES (?, 'Tester', ?, 'hash', ?, ?)",
                    userId, "u_" + suffix, "EMP-" + suffix, deptId);
            h.jdbc().update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op1', ?, 'IN_HOUSE')",
                    op1Id, "OP1-" + suffix, secId);
            h.jdbc().update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, ?, 'Op2', ?, 'IN_HOUSE')",
                    op2Id, "OP2-" + suffix, secId);
            h.jdbc().update("INSERT INTO process_templates (id, code, name, status) VALUES (?, ?, ?, 'ACTIVE')",
                    tplId, "TPL-" + suffix, "Tpl " + suffix);
            h.jdbc().update("INSERT INTO products (id, name) VALUES (?, ?)", prodId, prodName);
            h.jdbc().update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                    poId, "PO-" + suffix, userId);
            h.jdbc().update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                            + "VALUES (?, ?, ?, 'MANUAL', 'DRAFT_INTAKE', ?)",
                    scId, "SC-" + suffix, poId, userId);
            h.jdbc().update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)",
                    scProdId, scId, prodId, qty);
            h.jdbc().update(
                    "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                            + "VALUES (?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), "
                            + "       (?, ?, ?, ?, 3, 'OPERATION', ?), (?, ?, ?, ?, 4, 'OPERATION', ?)",
                    UUID.randomUUID(), scId, scProdId, tplId,
                    UUID.randomUUID(), scId, scProdId, tplId,
                    UUID.randomUUID(), scId, scProdId, tplId, op1Id,
                    UUID.randomUUID(), scId, scProdId, tplId, op2Id);
        });
        return new SeededSc(userId, poId, scId, scProdId, prodId, prodName, tplId);
    }

    @Test
    void concurrencyGuardsRollbackAndCancelCascadeDrillsOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_6_drills", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            Harness h = createHarness(ds);

            // 1. Two simultaneous start requests -> 1 succeeds, 1 rejected, no duplicates
            SeededSc s1 = seedDraftSc(h, "A1", 4);
            ExecutorService pool1 = Executors.newFixedThreadPool(2);
            CountDownLatch r1 = new CountDownLatch(2);
            CountDownLatch g1 = new CountDownLatch(1);
            List<Future<Throwable>> f1 = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                f1.add(pool1.submit(() -> {
                    r1.countDown();
                    g1.await(5, TimeUnit.SECONDS);
                    try {
                        h.tx().executeWithoutResult(st -> h.scService().startProduction(s1.scId(), new SizeCardStartRequest(0L)));
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                }));
            }
            assertTrue(r1.await(5, TimeUnit.SECONDS));
            g1.countDown();
            int ok1 = 0;
            int rej1 = 0;
            for (Future<Throwable> f : f1) {
                Throwable t = f.get(15, TimeUnit.SECONDS);
                if (t == null) {
                    ok1++;
                } else {
                    assertTrue(t instanceof BusinessRuleException || t instanceof ConflictException || t instanceof ConcurrencyFailureException,
                            "Unexpected: " + t);
                    rej1++;
                }
            }
            pool1.shutdownNow();
            assertEquals(1, ok1);
            assertEquals(1, rej1);
            assertEquals(4, h.jdbc().queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, s1.scId()));
            assertEquals(8, h.jdbc().queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ?", Integer.class, s1.scId()));

            // 2. Concurrent start vs edit & selectTemplate -> no deadlock
            SeededSc s2 = seedDraftSc(h, "A2", 3);
            ExecutorService pool2 = Executors.newFixedThreadPool(3);
            CountDownLatch r2 = new CountDownLatch(3);
            CountDownLatch g2 = new CountDownLatch(1);
            Future<Throwable> fStart = pool2.submit(() -> {
                r2.countDown();
                g2.await(5, TimeUnit.SECONDS);
                try {
                    h.tx().executeWithoutResult(st -> h.scService().startProduction(s2.scId(), new SizeCardStartRequest(0L)));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Future<Throwable> fEdit = pool2.submit(() -> {
                r2.countDown();
                g2.await(5, TimeUnit.SECONDS);
                try {
                    h.tx().executeWithoutResult(st -> h.scProductService().updateProduct(
                            s2.scId(), s2.scProdId(), new UpdateSizeCardProductRequest(s2.prodName(), 5, 0L, false, false)));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Future<Throwable> fSelect = pool2.submit(() -> {
                r2.countDown();
                g2.await(5, TimeUnit.SECONDS);
                try {
                    h.tx().executeWithoutResult(st -> h.tplSelectionService().selectTemplate(
                            s2.scId(), s2.scProdId(), new SelectProductTemplateRequest(s2.tplId(), 0L, false)));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            assertTrue(r2.await(5, TimeUnit.SECONDS));
            g2.countDown();
            for (Future<Throwable> f : List.of(fStart, fEdit, fSelect)) {
                Throwable t = f.get(15, TimeUnit.SECONDS);
                if (t != null) {
                    assertFalse(String.valueOf(t.getMessage()).contains("40P01"), "Deadlock: " + t.getMessage());
                }
            }
            pool2.shutdownNow();
            assertEquals(ScStatus.ACTIVE.name(), h.jdbc().queryForObject("SELECT status FROM sc_headers WHERE id = ?", String.class, s2.scId()));
            Integer qty2 = h.jdbc().queryForObject("SELECT quantity FROM sc_products WHERE id = ?", Integer.class, s2.scProdId());
            Integer pcs2 = h.jdbc().queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, s2.scId());
            assertEquals(qty2, pcs2);

            // 3. Post-start guards: convertToSet rejected; check extension PATCH behavior
            assertThrows(BusinessRuleException.class, () -> h.tx().executeWithoutResult(st ->
                    h.scProductService().convertToSet(s1.scId(), s1.scProdId(), new ConvertSizeCardProductToSetRequest(0L))));
            var extResp = h.tx().execute(st -> h.scProductService().updateProductExtension(
                    s1.prodId(), new UpdateProductExtensionRequest(true)));
            System.out.println("POST_START_EXTENSION_PATCH_RESULT isExtension=" + extResp.isExtension());

            // 4. Rollback drill
            SeededSc s4 = seedDraftSc(h, "A4", 3);
            assertThrows(IllegalStateException.class, () -> h.tx().executeWithoutResult(st -> {
                h.scService().startProduction(s4.scId(), new SizeCardStartRequest(0L));
                throw new IllegalStateException("Forced failure inside start transaction");
            }));
            assertEquals(ScStatus.DRAFT_INTAKE.name(), h.jdbc().queryForObject("SELECT status FROM sc_headers WHERE id = ?", String.class, s4.scId()));
            assertEquals(0, h.jdbc().queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, s4.scId()));
            assertEquals(0, h.jdbc().queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ?", Integer.class, s4.scId()));

            // 5. Cancel cascade drill with terminal COMPLETED / SCRAPPED pieces and PASSED / FAILED ops
            SeededSc s5 = seedDraftSc(h, "A5", 4);
            h.tx().executeWithoutResult(st -> h.scService().startProduction(s5.scId(), new SizeCardStartRequest(0L)));
            List<UUID> pieceIds = h.jdbc().queryForList(
                    "SELECT id FROM pieces WHERE sc_id = ? ORDER BY serial_no ASC", UUID.class, s5.scId());
            h.tx().executeWithoutResult(st -> {
                h.jdbc().update("UPDATE pieces SET status = 'COMPLETED' WHERE id = ?", pieceIds.get(0));
                h.jdbc().update("UPDATE piece_operations SET status = 'PASSED' WHERE piece_id = ?", pieceIds.get(0));
                h.jdbc().update("UPDATE pieces SET status = 'SCRAPPED' WHERE id = ?", pieceIds.get(1));
                h.jdbc().update("UPDATE piece_operations po SET status = 'PASSED' FROM sc_product_template_steps st "
                        + "WHERE po.snapshot_step_id = st.id AND po.piece_id = ? AND st.step_order = 3", pieceIds.get(1));
                h.jdbc().update("UPDATE piece_operations po SET status = 'FAILED' FROM sc_product_template_steps st "
                        + "WHERE po.snapshot_step_id = st.id AND po.piece_id = ? AND st.step_order = 4", pieceIds.get(1));
            });
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(
                            new AuthenticatedUser(s5.userId(), "EMP-A5", List.of("ADMIN"), false), null, List.of()));
            try {
                h.tx().executeWithoutResult(st -> h.scService().cancel(
                        s5.scId(), new CancelRecordRequest("Customer cancelled production", 1L)));
            } finally {
                SecurityContextHolder.clearContext();
            }

            assertEquals("COMPLETED", h.jdbc().queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pieceIds.get(0)));
            assertEquals("SCRAPPED", h.jdbc().queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pieceIds.get(1)));
            assertEquals("CANCELLED", h.jdbc().queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pieceIds.get(2)));
            assertEquals("CANCELLED", h.jdbc().queryForObject("SELECT status FROM pieces WHERE id = ?", String.class, pieceIds.get(3)));
            assertEquals(2, h.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND status = 'PASSED'", Integer.class, pieceIds.get(0)));
            assertEquals(1, h.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE piece_id = ? AND status = 'FAILED'", Integer.class, pieceIds.get(1)));
            assertEquals(4, h.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_operations WHERE piece_id IN (?, ?) AND status = 'CANCELLED'",
                    Integer.class, pieceIds.get(2), pieceIds.get(3)));
            assertEquals(2, h.jdbc().queryForObject(
                    "SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'PIECE_CANCELLED'", Integer.class, s5.scId()));
        });
    }
}
