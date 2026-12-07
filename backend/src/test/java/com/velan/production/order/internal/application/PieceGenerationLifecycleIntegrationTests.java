package com.velan.production.order.internal.application;

import com.velan.production.engineering.api.TemplateApplyPreviewRequest;
import com.velan.production.engineering.api.TemplateApplyPreviewResponse;
import com.velan.production.engineering.api.TemplateApplyReportResponse;
import com.velan.production.engineering.api.TemplateApplySaveRequest;
import com.velan.production.engineering.internal.application.TemplateApplyService;
import com.velan.production.order.api.CancelRecordRequest;
import com.velan.production.order.api.SelectProductTemplateRequest;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * DB-backed integration tests for Phase 19.4 wiring, guards, apply-engine skip, and cancel cascade.
 * Executed at the Phase 19.6 gate with REQUIRE_DB_TESTS=true.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "REQUIRE_DB_TESTS", matches = "true")
class PieceGenerationLifecycleIntegrationTests {

    @Autowired
    private SizeCardService sizeCardService;

    @Autowired
    private ProductTemplateSelectionService templateSelectionService;

    @Autowired
    private TemplateApplyService templateApplyService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void startGenerateSelectTemplateBlockApplySkipAndCancelCascade() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        UUID deptId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID op1Id = UUID.randomUUID();
        UUID op2Id = UUID.randomUUID();
        UUID tplId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID activeScId = UUID.randomUUID();
        UUID activeScProdId = UUID.randomUUID();
        UUID draftScId = UUID.randomUUID();
        UUID draftScProdId = UUID.randomUUID();

        tx.executeWithoutResult(status -> {
            jdbcTemplate.update("INSERT INTO departments (id, code, name) VALUES (?, ?, ?)",
                    deptId, "D194-" + deptId.toString().substring(0, 6), "Dept 19.4");
            jdbcTemplate.update(
                    "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                            + "VALUES (?, 'Tester', ?, 'hash', ?, ?)",
                    userId, "u194_" + userId.toString().substring(0, 6),
                    "EMP194-" + userId.toString().substring(0, 6), deptId);
            jdbcTemplate.update("INSERT INTO operations (id, code, name, kind) VALUES (?, ?, 'Op1', 'IN_HOUSE')",
                    op1Id, "OP194A-" + op1Id.toString().substring(0, 6));
            jdbcTemplate.update("INSERT INTO operations (id, code, name, kind) VALUES (?, ?, 'Op2', 'IN_HOUSE')",
                    op2Id, "OP194B-" + op2Id.toString().substring(0, 6));
            jdbcTemplate.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, ?, 'Tpl 19.4', 'ACTIVE')",
                    tplId, "TPL194-" + tplId.toString().substring(0, 6));
            jdbcTemplate.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                            + "VALUES (?, ?, 1, 'OPERATION', ?)",
                    UUID.randomUUID(), tplId, op1Id);
            jdbcTemplate.update("INSERT INTO products (id, name) VALUES (?, ?)",
                    productId, "Flange-" + productId.toString().substring(0, 6));
            jdbcTemplate.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, ?, 'MANUAL', ?)",
                    poId, "PO194-" + poId.toString().substring(0, 6), userId);

            // Active SC candidate
            jdbcTemplate.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                            + "VALUES (?, ?, ?, 'MANUAL', 'DRAFT_INTAKE', ?)",
                    activeScId, "SC194A-" + activeScId.toString().substring(0, 6), poId, userId);
            jdbcTemplate.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 3)",
                    activeScProdId, activeScId, productId);
            jdbcTemplate.update(
                    "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                            + "VALUES (?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), (?, ?, ?, ?, 3, 'OPERATION', ?)",
                    UUID.randomUUID(), activeScId, activeScProdId, tplId,
                    UUID.randomUUID(), activeScId, activeScProdId, tplId,
                    UUID.randomUUID(), activeScId, activeScProdId, tplId, op1Id);

            // Draft SC candidate
            jdbcTemplate.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                            + "VALUES (?, ?, ?, 'MANUAL', 'DRAFT_INTAKE', ?)",
                    draftScId, "SC194D-" + draftScId.toString().substring(0, 6), poId, userId);
            jdbcTemplate.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)",
                    draftScProdId, draftScId, productId);
            jdbcTemplate.update(
                    "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                            + "VALUES (?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), (?, ?, ?, ?, 3, 'OPERATION', ?)",
                    UUID.randomUUID(), draftScId, draftScProdId, tplId,
                    UUID.randomUUID(), draftScId, draftScProdId, tplId,
                    UUID.randomUUID(), draftScId, draftScProdId, tplId, op1Id);
        });

        // 1. startProduction creates pieces & operations atomically
        var started = sizeCardService.startProduction(activeScId, new SizeCardStartRequest(0L));
        assertEquals(ScStatus.ACTIVE, started.status());
        assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, activeScId));
        assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ?", Integer.class, activeScId));

        // 2. selectTemplate blocked after start
        assertThrows(BusinessRuleException.class, () -> templateSelectionService.selectTemplate(
                activeScId, activeScProdId, new SelectProductTemplateRequest(tplId, 0L, false)));

        // 3. TemplateApplyService skips ACTIVE product (PIECES_GENERATED) and updates DRAFT_INTAKE product
        TemplateApplyPreviewResponse preview = templateApplyService.preview(
                tplId, new TemplateApplyPreviewRequest(0L, List.of(op1Id, op2Id)));
        TemplateApplyReportResponse report = templateApplyService.saveWithApply(
                tplId, new TemplateApplySaveRequest(0L, "Tpl 19.4", null, List.of(op1Id, op2Id), true, preview.previewToken()));
        assertEquals(1, report.updatedCount());
        assertEquals(1, report.skippedCount());

        // 4. 10-char cancel reason throws ValidationException (not 500)
        assertThrows(ValidationException.class,
                () -> sizeCardService.cancel(activeScId, new CancelRecordRequest("1234567890", 1L)));

        // 5. Cancel cascade: pieces & piece_operations -> CANCELLED, piece_events = 3
        sizeCardService.cancel(activeScId, new CancelRecordRequest("12345678901", 1L));
        assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pieces WHERE sc_id = ? AND status = 'CANCELLED'", Integer.class, activeScId));
        assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'CANCELLED'", Integer.class, activeScId));
        assertEquals(3, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'PIECE_CANCELLED'", Integer.class, activeScId));
    }
}
