package com.velan.production.order.internal.application;

import com.velan.production.engineering.api.TemplateApplyPreviewRequest;
import com.velan.production.engineering.api.TemplateApplyPreviewResponse;
import com.velan.production.engineering.api.TemplateApplyReportResponse;
import com.velan.production.engineering.api.TemplateApplySaveRequest;
import com.velan.production.engineering.internal.application.TemplateApplyService;
import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcTemplateApplyRepository;
import com.velan.production.order.api.CancelRecordRequest;
import com.velan.production.order.api.SelectProductTemplateRequest;
import com.velan.production.order.api.SizeCardStartRequest;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PieceGenerationLifecycleIntegrationTests {

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T val) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(val);
        when(p.getIfAvailable(any())).thenReturn(val);
        return p;
    }

    @Test
    void startGenerateSelectTemplateBlockApplySkipAndCancelCascade() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_19_4_it", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbcTemplate = new JdbcTemplate(ds);
            PlatformTransactionManager txMgr = new DataSourceTransactionManager(ds);
            TransactionTemplate tx = new TransactionTemplate(txMgr);

            JdbcOrderRepository orderRepo = new JdbcOrderRepository(providerOf(jdbcTemplate));
            AuditService auditService = mock(AuditService.class);
            PieceGenerationService pieceGen = new PieceGenerationService(orderRepo, auditService);
            OrderProductResolver resolver = new OrderProductResolver(orderRepo, auditService);
            SizeCardService sizeCardService = new SizeCardService(
                    orderRepo, resolver, new SetProductSplitter(), pieceGen,
                    auditService, mock(ApplicationEventPublisher.class), providerOf(Clock.systemUTC()));

            JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(providerOf(jdbcTemplate));
            JdbcTemplateApplyRepository applyRepo = new JdbcTemplateApplyRepository(providerOf(jdbcTemplate));
            TemplateApplyService templateApplyService = new TemplateApplyService(
                    tplRepo, applyRepo, auditService, providerOf(Clock.systemUTC()), providerOf(txMgr));

            var tplSelectionService = new ProductTemplateSelectionService(
                    orderRepo, null, null, auditService, providerOf(Clock.systemUTC()));

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID paramId = UUID.randomUUID();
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
                jdbcTemplate.update("INSERT INTO departments (id, code, name) VALUES (?, 'D194', 'Dept 19.4')", deptId);
                jdbcTemplate.update("INSERT INTO sections (id, code, name) VALUES (?, 'S194', 'Sec 19.4')", secId);
                jdbcTemplate.update(
                        "INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                                + "VALUES (?, 'Tester', 'u194', 'hash', 'EMP194', ?)",
                        userId, deptId);
                jdbcTemplate.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP194A', 'Op1', ?, 'IN_HOUSE')", op1Id, secId);
                jdbcTemplate.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP194B', 'Op2', ?, 'IN_HOUSE')", op2Id, secId);
                jdbcTemplate.update("INSERT INTO parameters (id, code, name, kind, data_type) VALUES (?, 'PRM194', 'Param 194', 'DYNAMIC', 'NUMERIC')", paramId);
                jdbcTemplate.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (?, ?, ?, 1), (?, ?, ?, 1)",
                        UUID.randomUUID(), op1Id, paramId, UUID.randomUUID(), op2Id, paramId);
                jdbcTemplate.update("INSERT INTO process_templates (id, code, name, status) VALUES (?, 'TPL194', 'Tpl 19.4', 'ACTIVE')", tplId);
                jdbcTemplate.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                        + "VALUES (?, ?, 1, 'OPERATION', ?)", UUID.randomUUID(), tplId, op1Id);
                jdbcTemplate.update("INSERT INTO products (id, name) VALUES (?, 'Flange-194')", productId);
                jdbcTemplate.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO194', 'MANUAL', ?)", poId, userId);

                jdbcTemplate.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES (?, 'SC194A', ?, 'MANUAL', 'DRAFT_INTAKE', ?)", activeScId, poId, userId);
                jdbcTemplate.update("INSERT INTO sc_products (id, sc_id, product_id, quantity, design_confirmed) VALUES (?, ?, ?, 3, TRUE)",
                        activeScProdId, activeScId, productId);
                jdbcTemplate.update("INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) "
                        + "VALUES (?, ?, ?, 'ISSUED', 'MANUAL') ON CONFLICT (sc_product_id) DO UPDATE SET status = 'ISSUED'",
                        UUID.randomUUID(), activeScProdId, activeScId);
                jdbcTemplate.update(
                        "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                + "VALUES (?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), (?, ?, ?, ?, 3, 'OPERATION', ?)",
                        UUID.randomUUID(), activeScId, activeScProdId, tplId,
                        UUID.randomUUID(), activeScId, activeScProdId, tplId,
                        UUID.randomUUID(), activeScId, activeScProdId, tplId, op1Id);

                jdbcTemplate.update("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES (?, 'SC194D', ?, 'MANUAL', 'DRAFT_INTAKE', ?)", draftScId, poId, userId);
                jdbcTemplate.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 2)",
                        draftScProdId, draftScId, productId);
                jdbcTemplate.update(
                        "INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                                + "VALUES (?, ?, ?, ?, 1, 'DESIGN', NULL), (?, ?, ?, ?, 2, 'RM', NULL), (?, ?, ?, ?, 3, 'OPERATION', ?)",
                        UUID.randomUUID(), draftScId, draftScProdId, tplId,
                        UUID.randomUUID(), draftScId, draftScProdId, tplId,
                        UUID.randomUUID(), draftScId, draftScProdId, tplId, op1Id);
            });

            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(
                            new AuthenticatedUser(userId, "EMP194", List.of("PM", "ADMIN"), false), null, List.of()));
            try {
                // 1. startProduction creates pieces & operations atomically
                var started = tx.execute(st -> sizeCardService.startProduction(activeScId, new SizeCardStartRequest(0L)));
                assertEquals(ScStatus.ACTIVE, started.status());
                assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM pieces WHERE sc_id = ?", Integer.class, activeScId));
                assertEquals(3, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM piece_operations WHERE sc_id = ?", Integer.class, activeScId));

                // 2. selectTemplate blocked after start
                assertThrows(BusinessRuleException.class, () -> tx.executeWithoutResult(
                        st -> tplSelectionService.selectTemplate(
                                activeScId, activeScProdId, new SelectProductTemplateRequest(tplId, 0L, false))));

                // 3. TemplateApplyService skips ACTIVE product (PIECES_GENERATED) and updates DRAFT_INTAKE product
                TemplateApplyPreviewResponse preview = templateApplyService.preview(
                        tplId, new TemplateApplyPreviewRequest(0L, List.of(op1Id, op2Id)));
                TemplateApplyReportResponse report = templateApplyService.saveWithApply(
                        tplId, new TemplateApplySaveRequest(0L, "Tpl 19.4", null, List.of(op1Id, op2Id), true, preview.previewToken()));
                assertEquals(1, report.updatedCount());
                assertEquals(1, report.skippedCount());

                // 4. 10-char cancel reason throws ValidationException (not 500)
                assertThrows(ValidationException.class, () -> tx.executeWithoutResult(
                        st -> sizeCardService.cancel(activeScId, new CancelRecordRequest("1234567890", 1L))));

                // 5. Cancel cascade
                tx.executeWithoutResult(
                        st -> sizeCardService.cancel(activeScId, new CancelRecordRequest("12345678901", 1L)));
                assertEquals(3, jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM pieces WHERE sc_id = ? AND status = 'CANCELLED'", Integer.class, activeScId));
                assertEquals(3, jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM piece_operations WHERE sc_id = ? AND status = 'CANCELLED'", Integer.class, activeScId));
                assertEquals(3, jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM piece_events WHERE sc_id = ? AND event_type = 'PIECE_CANCELLED'", Integer.class, activeScId));
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }
}
