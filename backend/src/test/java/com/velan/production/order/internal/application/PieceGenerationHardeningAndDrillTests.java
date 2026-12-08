package com.velan.production.order.internal.application;

import com.velan.production.engineering.api.ProductTemplateSnapshotService;
import com.velan.production.engineering.internal.domain.OperationKind;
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
            ProductTemplateSelectionService tplSelectionService,
            ProductTemplateSnapshotService snapshotService) {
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
        ProductTemplateSnapshotService snapshotService = mock(ProductTemplateSnapshotService.class);
        ProductTemplateSelectionService tplSelectionService = new ProductTemplateSelectionService(
                orderRepo, null, snapshotService, auditService, providerOf(Clock.systemUTC()));
        return new Harness(jdbc, tx, scService, scProductService, tplSelectionService, snapshotService);
    }

    private record SeededSc(UUID userId, UUID poId, UUID scId, UUID scProdId, UUID prodId, String prodName, UUID tplId, UUID tplStep1Id, UUID op1Id) {
    }

    private SeededSc seedDraftSc(Harness h, String suffix, int qty) {
        UUID deptId = UUID.randomUUID();
        UUID secId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID op1Id = UUID.randomUUID();
        UUID op2Id = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        UUID tplStep1Id = UUID.randomUUID();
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
            h.jdbc().update(
                    "INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (?, ?, 1, 'OPERATION', ?)",
                    tplStep1Id, tplId, op1Id);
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
        return new SeededSc(userId, poId, scId, scProdId, prodId, prodName, tplId, tplStep1Id, op1Id);
    }

    @Test
    void simultaneousStartRequestsAllowExactlyOneAndPreventDuplicates() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_7_a", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            SeededSc s = seedDraftSc(h, "A", 4);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Throwable>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    try {
                        h.tx().executeWithoutResult(st -> h.scService().startProduction(s.scId(), new SizeCardStartRequest(0L)));
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            int ok = 0;
            int rej = 0;
            for (Future<Throwable> f : futures) {
                Throwable t = f.get(15, TimeUnit.SECONDS);
                if (t == null) {
                    ok++;
                } else {
                    assertTrue(t instanceof BusinessRuleException || t instanceof ConflictException || t instanceof ConcurrencyFailureException,
                            "Unexpected exception: " + t);
                    rej++;
                }
            }
            pool.shutdownNow();
            assertEquals(1, ok);
            assertEquals(1, rej);
            assertEquals(4, h.jdbc().queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, s.scId()));
            assertEquals(8, h.jdbc().queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ?", Integer.class, s.scId()));
        });
    }

    @Test
    void concurrentStartVsProductEditAndSelectTemplateSerializeWithoutDeadlock() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_7_b", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            SeededSc s = seedDraftSc(h, "B", 3);
            when(h.snapshotService().getStepsToFreezeForProduct(s.tplId())).thenReturn(List.of(
                    new ProductTemplateSnapshotService.FrozenTemplateStep(
                            s.tplId(), s.tplStep1Id(), 1, s.op1Id(), "OP1-B", "Op1", OperationKind.IN_HOUSE)));
            ExecutorService pool = Executors.newFixedThreadPool(3);
            CountDownLatch ready = new CountDownLatch(3);
            CountDownLatch go = new CountDownLatch(1);

            Future<Throwable> fStart = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                try {
                    h.tx().executeWithoutResult(st -> h.scService().startProduction(s.scId(), new SizeCardStartRequest(0L)));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Future<Throwable> fEdit = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                try {
                    h.tx().executeWithoutResult(st -> h.scProductService().updateProduct(
                            s.scId(), s.scProdId(), new UpdateSizeCardProductRequest(s.prodName(), 5, 0L, false, false)));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Future<Throwable> fSelect = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                try {
                    h.tx().executeWithoutResult(st -> h.tplSelectionService().selectTemplate(
                            s.scId(), s.scProdId(), new SelectProductTemplateRequest(s.tplId(), 0L, false)));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            for (Future<Throwable> f : List.of(fStart, fEdit, fSelect)) {
                Throwable t = f.get(15, TimeUnit.SECONDS);
                if (t != null) {
                    assertFalse(String.valueOf(t.getMessage()).contains("40P01"), "Deadlock: " + t.getMessage());
                    assertTrue(t instanceof BusinessRuleException || t instanceof ConflictException || t instanceof ConcurrencyFailureException,
                            "Unexpected exception: " + t);
                }
            }
            pool.shutdownNow();
            // If edit won first and bumped sc_product version, start still succeeds because start does not depend on sc_product version
            assertEquals(ScStatus.ACTIVE.name(), h.jdbc().queryForObject("SELECT status FROM sc_headers WHERE id = ?", String.class, s.scId()));
            Integer qty = h.jdbc().queryForObject("SELECT quantity FROM sc_products WHERE id = ?", Integer.class, s.scProdId());
            Integer pcs = h.jdbc().queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, s.scId());
            assertEquals(qty, pcs);
        });
    }

    @Test
    void convertToSetRejectedAfterPiecesExist() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_7_c", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            SeededSc s = seedDraftSc(h, "C", 4);
            h.tx().executeWithoutResult(st -> h.scService().startProduction(s.scId(), new SizeCardStartRequest(0L)));
            assertThrows(BusinessRuleException.class, () -> h.tx().executeWithoutResult(st ->
                    h.scProductService().convertToSet(s.scId(), s.scProdId(), new ConvertSizeCardProductToSetRequest(0L))));
        });
    }

    @Test
    void rollbackDrillLeavesDraftIntakeAndZeroPiecesAndOperations() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_7_d", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            SeededSc s = seedDraftSc(h, "D", 3);
            assertThrows(IllegalStateException.class, () -> h.tx().executeWithoutResult(st -> {
                h.scService().startProduction(s.scId(), new SizeCardStartRequest(0L));
                throw new IllegalStateException("Forced failure inside start transaction");
            }));
            assertEquals(ScStatus.DRAFT_INTAKE.name(), h.jdbc().queryForObject("SELECT status FROM sc_headers WHERE id = ?", String.class, s.scId()));
            assertEquals(0, h.jdbc().queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, s.scId()));
            assertEquals(0, h.jdbc().queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ?", Integer.class, s.scId()));
        });
    }

    @Test
    void cancelCascadePreservesTerminalPiecesAndOperationsAndLogsPieceEvents() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_7_e", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            SeededSc s = seedDraftSc(h, "E", 4);
            h.tx().executeWithoutResult(st -> h.scService().startProduction(s.scId(), new SizeCardStartRequest(0L)));
            List<UUID> pieceIds = h.jdbc().queryForList(
                    "SELECT id FROM pieces WHERE sc_id = ? ORDER BY serial_no ASC", UUID.class, s.scId());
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
                            new AuthenticatedUser(s.userId(), "EMP-E", List.of("ADMIN"), false), null, List.of()));
            try {
                h.tx().executeWithoutResult(st -> h.scService().cancel(
                        s.scId(), new CancelRecordRequest("Customer cancelled production", 1L)));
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
                    "SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'PIECE_CANCELLED'", Integer.class, s.scId()));
        });
    }

    @Test
    void extensionPatchBlockedWith422AfterPiecesExist() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_7_f", (conn, schema) -> {
            Harness h = createHarness(DatabaseTestSupport.getSharedDataSource(cfg, schema));
            SeededSc s = seedDraftSc(h, "F", 2);
            h.tx().executeWithoutResult(st -> h.scService().startProduction(s.scId(), new SizeCardStartRequest(0L)));

            BusinessRuleException ex = assertThrows(BusinessRuleException.class, () -> h.tx().executeWithoutResult(st ->
                    h.scProductService().updateProductExtension(s.prodId(), new UpdateProductExtensionRequest(true))));
            assertTrue(ex.getMessage().contains("pieces have been generated"));
        });
    }
}
