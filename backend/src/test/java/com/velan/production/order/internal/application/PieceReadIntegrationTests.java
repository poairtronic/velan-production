package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceDetailResponse;
import com.velan.production.order.api.PieceSummaryResponse;
import com.velan.production.order.api.SizeCardPiecesSummaryResponse;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Clock;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PieceReadIntegrationTests {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T val) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(val);
        when(p.getIfAvailable(any())).thenReturn(val);
        return p;
    }

    @Test
    void listPagingFiltersCurrentOperationDetailOrderingSummary404sAndQueryCounts() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_5_it", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbcTemplate = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            JdbcOrderRepository realRepo = new JdbcOrderRepository(providerOf(jdbcTemplate));
            JdbcOrderRepository spyRepo = Mockito.spy(realRepo);
            AuditService auditService = mock(AuditService.class);
            PieceGenerationService pieceGen = new PieceGenerationService(realRepo, auditService);
            OrderProductResolver resolver = new OrderProductResolver(realRepo, auditService);
            SizeCardService sizeCardService = new SizeCardService(
                    realRepo, resolver, new SetProductSplitter(), pieceGen,
                    auditService, mock(ApplicationEventPublisher.class), providerOf(Clock.systemUTC()));
            PieceReadService pieceReadService = new PieceReadService(spyRepo);

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID op1Id = UUID.randomUUID();
            UUID op2Id = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID prod1Id = UUID.randomUUID();
            UUID prod2Id = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProd1Id = UUID.randomUUID();
            UUID scProd2Id = UUID.randomUUID();

            tx.executeWithoutResult(status -> {
                jdbcTemplate.update("INSERT INTO departments (id, code, name) VALUES (?, 'D195', 'Dept 19.5')", deptId);
                jdbcTemplate.update("INSERT INTO sections (id, code, name) VALUES (?, 'S195', 'Sec 19.5')", secId);
                jdbcTemplate.update(
                        "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                                + "VALUES (?, 'Tester', 'u195', 'hash', 'EMP195', ?)",
                        userId, deptId);
                jdbcTemplate.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP195A', 'Facing', ?, 'IN_HOUSE')", op1Id, secId);
                jdbcTemplate.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP195B', 'Turning', ?, 'IN_HOUSE')", op2Id, secId);
                jdbcTemplate.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, 'TPL195', 'Tpl 19.5', 'ACTIVE')", tplId);
                jdbcTemplate.update("INSERT INTO products (id, name) VALUES (?, 'Body-195')", prod1Id);
                jdbcTemplate.update("INSERT INTO products (id, name) VALUES (?, 'Spindle-195')", prod2Id);
                jdbcTemplate.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO195', 'MANUAL', ?)", poId, userId);
                jdbcTemplate.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES (?, 'SC195', ?, 'MANUAL', 'DRAFT_INTAKE', ?)", scId, poId, userId);
                jdbcTemplate.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, design_confirmed) VALUES (?, ?, ?, 3, TRUE), (?, ?, ?, 2, TRUE)",
                        scProd1Id, scId, prod1Id, scProd2Id, scId, prod2Id);
                jdbcTemplate.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                        + "VALUES (?, ?, ?, 'ISSUED', 'MANUAL'), (?, ?, ?, 'ISSUED', 'MANUAL') "
                        + "ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'",
                        UUID.randomUUID(), scProd1Id, scId, UUID.randomUUID(), scProd2Id, scId);
                jdbcTemplate.update(
                        "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                + "VALUES (?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), "
                                + "       (?, ?, ?, ?, 3, 'OPERATION', ?), (?, ?, ?, ?, 4, 'OPERATION', ?), "
                                + "       (?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), "
                                + "       (?, ?, ?, ?, 3, 'OPERATION', ?)",
                        UUID.randomUUID(), scId, scProd1Id, tplId,
                        UUID.randomUUID(), scId, scProd1Id, tplId,
                        UUID.randomUUID(), scId, scProd1Id, tplId, op1Id,
                        UUID.randomUUID(), scId, scProd1Id, tplId, op2Id,
                        UUID.randomUUID(), scId, scProd2Id, tplId,
                        UUID.randomUUID(), scId, scProd2Id, tplId,
                        UUID.randomUUID(), scId, scProd2Id, tplId, op1Id);
            });

            tx.executeWithoutResult(st -> sizeCardService.startProduction(scId, new SizeCardStartRequest(0L)));

            // 1. Paging and query count <= 3
            Mockito.clearInvocations(spyRepo);
            PageQuery.PageResult<PieceSummaryResponse> page0 =
                    pieceReadService.listProductPieces(scId, scProd1Id, null, null, 0, 2);
            assertEquals(2, page0.items().size());
            assertEquals(3L, page0.totalElements());
            assertEquals(1, page0.items().get(0).serialNo());
            assertEquals(2, page0.items().get(1).serialNo());
            verify(spyRepo, times(1)).checkProductAndCountPieces(scId, scProd1Id, null, null);
            verify(spyRepo, times(1)).findProductPiecesPage(scId, scProd1Id, null, null, 2, 0);
            verify(spyRepo, times(1)).findPieceOperationsForPieceIds(any());

            PageQuery.PageResult<PieceSummaryResponse> filtered =
                    pieceReadService.listProductPieces(scId, scProd1Id, "AWAITING_MATERIAL", 2, 0, 50);
            assertEquals(1, filtered.items().size());
            assertEquals(2, filtered.items().getFirst().serialNo());

            // 2. Mark first operation PASSED on piece 1 and verify currentOperation advances to step 4
            UUID piece1Id = page0.items().getFirst().pieceId();
            tx.executeWithoutResult(status -> jdbcTemplate.update(
                    "UPDATE piece_operations po SET status = 'PASSED' "
                            + "FROM sc_product_template_steps s "
                            + "WHERE po.snapshot_step_id = s.id AND po.piece_id = ? AND s.step_order = 3",
                    piece1Id));
            PageQuery.PageResult<PieceSummaryResponse> afterPass =
                    pieceReadService.listProductPieces(scId, scProd1Id, null, 1, 0, 50);
            assertEquals(1, afterPass.items().getFirst().completedOperations());
            assertNotNull(afterPass.items().getFirst().currentOperation());
            assertEquals(4, afterPass.items().getFirst().currentOperation().stepOrder());

            // 3. Detail ordering and query count <= 2
            Mockito.clearInvocations(spyRepo);
            PieceDetailResponse detail = pieceReadService.getPieceDetail(piece1Id);
            assertEquals(2, detail.operations().size());
            assertEquals(3, detail.operations().get(0).stepOrder());
            assertEquals(4, detail.operations().get(1).stepOrder());
            verify(spyRepo, times(1)).findPieceHeader(piece1Id);
            verify(spyRepo, times(1)).findPieceOperationsDetail(piece1Id);

            // 4. Summary for 2 products and fixed 3 queries
            Mockito.clearInvocations(spyRepo);
            SizeCardPiecesSummaryResponse summary = pieceReadService.getSizeCardPiecesSummary(scId);
            assertEquals(2, summary.products().size());
            verify(spyRepo, times(1)).findSummaryProductsForSizeCard(scId);
            verify(spyRepo, times(1)).countPiecesByProductAndStatus(scId);
            verify(spyRepo, times(1)).countOperationsByProductAndStatus(scId);

            // 5. 404 cases
            UUID missing = UUID.randomUUID();
            assertThrows(NotFoundException.class,
                    () -> pieceReadService.listProductPieces(missing, scProd1Id, null, null, null, null));
            assertThrows(NotFoundException.class,
                    () -> pieceReadService.listProductPieces(scId, missing, null, null, null, null));
            assertThrows(NotFoundException.class, () -> pieceReadService.getPieceDetail(missing));
            assertThrows(NotFoundException.class, () -> pieceReadService.getSizeCardPiecesSummary(missing));
        });
    }
}
