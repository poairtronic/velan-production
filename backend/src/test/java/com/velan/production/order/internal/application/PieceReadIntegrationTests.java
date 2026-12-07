package com.velan.production.order.internal.application;

import com.velan.production.order.api.PieceDetailResponse;
import com.velan.production.order.api.PieceSummaryResponse;
import com.velan.production.order.api.SizeCardPiecesSummaryResponse;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.shared.error.NotFoundException;
import com.velan.production.shared.persistence.PageQuery;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * DB-backed integration tests for Phase 19.5 piece read endpoints.
 * Executed at the Phase 19.6 gate with REQUIRE_DB_TESTS=true.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class PieceReadIntegrationTests {

    @Autowired
    private SizeCardService sizeCardService;

    @Autowired
    private PieceReadService pieceReadService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void listPagingFiltersCurrentOperationDetailOrderingSummaryAnd404s() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        UUID deptId = UUID.randomUUID();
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
            jdbcTemplate.update("INSERT INTO departments (id, code, name) VALUES (?, ?, ?)",
                    deptId, "D195-" + deptId.toString().substring(0, 6), "Dept 19.5");
            jdbcTemplate.update(
                    "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                            + "VALUES (?, 'Tester', ?, 'hash', ?, ?)",
                    userId, "u195_" + userId.toString().substring(0, 6),
                    "EMP195-" + userId.toString().substring(0, 6), deptId);
            jdbcTemplate.update("INSERT INTO operations (id, code, name, kind) VALUES (?, ?, 'Facing', 'IN_HOUSE')",
                    op1Id, "OP195A-" + op1Id.toString().substring(0, 6));
            jdbcTemplate.update("INSERT INTO operations (id, code, name, kind) VALUES (?, ?, 'Turning', 'IN_HOUSE')",
                    op2Id, "OP195B-" + op2Id.toString().substring(0, 6));
            jdbcTemplate.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, ?, 'Tpl 19.5', 'ACTIVE')",
                    tplId, "TPL195-" + tplId.toString().substring(0, 6));
            jdbcTemplate.update("INSERT INTO products (id, name) VALUES (?, ?)",
                    prod1Id, "Body-" + prod1Id.toString().substring(0, 6));
            jdbcTemplate.update("INSERT INTO products (id, name) VALUES (?, ?)",
                    prod2Id, "Spindle-" + prod2Id.toString().substring(0, 6));
            jdbcTemplate.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                    poId, "PO195-" + poId.toString().substring(0, 6), userId);
            jdbcTemplate.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                            + "VALUES (?, ?, ?, 'MANUAL', 'DRAFT_INTAKE', ?)",
                    scId, "SC195-" + scId.toString().substring(0, 6), poId, userId);
            jdbcTemplate.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 3), (?, ?, ?, 2)",
                    scProd1Id, scId, prod1Id, scProd2Id, scId, prod2Id);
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

        sizeCardService.startProduction(scId, new SizeCardStartRequest(0L));

        // 1. Paging and filters
        PageQuery.PageResult<PieceSummaryResponse> page0 =
                pieceReadService.listProductPieces(scId, scProd1Id, null, null, 0, 2);
        assertEquals(2, page0.items().size());
        assertEquals(3L, page0.totalElements());
        assertEquals(1, page0.items().get(0).serialNo());
        assertEquals(2, page0.items().get(1).serialNo());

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

        // 3. Detail ordering
        PieceDetailResponse detail = pieceReadService.getPieceDetail(piece1Id);
        assertEquals(2, detail.operations().size());
        assertEquals(3, detail.operations().get(0).stepOrder());
        assertEquals(4, detail.operations().get(1).stepOrder());

        // 4. Summary for 2 products
        SizeCardPiecesSummaryResponse summary = pieceReadService.getSizeCardPiecesSummary(scId);
        assertEquals(2, summary.products().size());

        // 5. 404 cases
        UUID missing = UUID.randomUUID();
        assertThrows(NotFoundException.class,
                () -> pieceReadService.listProductPieces(missing, scProd1Id, null, null, null, null));
        assertThrows(NotFoundException.class,
                () -> pieceReadService.listProductPieces(scId, missing, null, null, null, null));
        assertThrows(NotFoundException.class, () -> pieceReadService.getPieceDetail(missing));
        assertThrows(NotFoundException.class, () -> pieceReadService.getSizeCardPiecesSummary(missing));
    }
}
