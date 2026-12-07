package com.velan.production.order.api;

import com.velan.production.engineering.api.ProcessTemplateCreateRequest;
import com.velan.production.engineering.api.ProcessTemplateDetailResponse;
import com.velan.production.engineering.api.ProcessTemplateVersionRequest;
import com.velan.production.engineering.api.TemplateApplyPreviewRequest;
import com.velan.production.engineering.api.TemplateApplyPreviewResponse;
import com.velan.production.engineering.api.TemplateApplySaveRequest;
import com.velan.production.engineering.api.TemplateSelectionService;
import com.velan.production.engineering.internal.application.ProcessTemplateService;
import com.velan.production.engineering.internal.application.TemplateApplyService;
import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcTemplateApplyRepository;
import com.velan.production.order.internal.application.OrderProductResolver;
import com.velan.production.order.internal.application.ProductTemplateSelectionService;
import com.velan.production.order.internal.application.SizeCardProductService;
import com.velan.production.order.internal.infrastructure.JdbcOrderRepository;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import java.sql.Statement;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProductTemplateSelectionIntegrationTests {

    @Test
    void selectionChangeRulesStartabilityLockingAndAuditWorkOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_sel_16_4", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID paramId = UUID.randomUUID();
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            UUID opInactive = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scCancelledId = UUID.randomUUID();
            UUID scArchivedId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();
            UUID scProdId = UUID.randomUUID();
            UUID scProdCancelledId = UUID.randomUUID();
            UUID scProdArchivedId = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D164', 'Dept 164')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'S164', 'Sec 164')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'Designer 164', 'des164', 'hash', 'EMP-164', '" + deptId + "')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, active) "
                        + "VALUES ('" + paramId + "', 'P164', 'OD', 'STATIC', 'NUMERIC', 'mm', 10.0, TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op1 + "', 'OP164-1', 'Turning', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op2 + "', 'OP164-2', 'Grinding', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + opInactive + "', 'OP164-3', 'Old Op', '" + secId + "', 'IN_HOUSE', FALSE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op1 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op2 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodId + "', 'APG Valve', TRUE)");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-164', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-164', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdId + "', '" + scId + "', '" + prodId + "', 10)");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, cancel_reason, cancelled_by, cancelled_at, created_by) "
                        + "VALUES ('" + scCancelledId + "', 'SC-164-C', '" + poId + "', 'MANUAL', 'CANCELLED', 'Cancelled for test', '" + userId + "', NOW(), '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdCancelledId + "', '" + scCancelledId + "', '" + prodId + "', 5)");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scArchivedId + "', 'SC-164-A', '" + poId + "', 'MANUAL', 'ARCHIVED', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdArchivedId + "', '" + scArchivedId + "', '" + prodId + "', 5)");
            }

            setAuthenticatedUser(userId, "DESIGNER");
            try {
                Harness h = buildHarness(ds, jdbc);

                // Create templates: tplA (ACTIVE, 1 step), tplB (ACTIVE, 2 steps), tplDraft (DRAFT), tplInactive (INACTIVE), tplFlagged (inactive op)
                ProcessTemplateDetailResponse tplA = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-A", "Template A", null, List.of(op1)));
                tplA = h.templateService().activate(tplA.id(), new ProcessTemplateVersionRequest(tplA.version()));

                ProcessTemplateDetailResponse tplB = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-B", "Template B", null, List.of(op1, op2)));
                tplB = h.templateService().activate(tplB.id(), new ProcessTemplateVersionRequest(tplB.version()));

                ProcessTemplateDetailResponse tplDraft = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-DRF", "Template Draft", null, List.of()));

                ProcessTemplateDetailResponse tplInactive = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-INA", "Template Inact", null, List.of(op1)));
                tplInactive = h.templateService().activate(tplInactive.id(), new ProcessTemplateVersionRequest(tplInactive.version()));
                tplInactive = h.templateService().deactivate(tplInactive.id(), new ProcessTemplateVersionRequest(tplInactive.version()));

                UUID tplFlaggedId = UUID.randomUUID();
                try (Statement st = conn.createStatement()) {
                    st.execute("INSERT INTO process_templates (id, code, name, status, active) VALUES ('" + tplFlaggedId + "', 'TPL-FLG', 'Flagged', 'ACTIVE', TRUE)");
                    st.execute("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + tplFlaggedId + "', 1, 'OPERATION', '" + opInactive + "')");
                }

                // 1. selectable-templates returns only tplA & tplB
                List<TemplateSelectionService.SelectableTemplateSummary> selectable =
                        h.selectionService().listSelectableTemplates(scId, scProdId);
                assertEquals(2, selectable.size());

                // 2. Reject DRAFT, INACTIVE, flagged templates with 422
                UUID draftId = tplDraft.id();
                UUID inactId = tplInactive.id();
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(draftId, 0L))));
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(inactId, 0L))));
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(tplFlaggedId, 0L))));

                // 3. Reject CANCELLED and ARCHIVED SCs with 422
                UUID tplAId = tplA.id();
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(scCancelledId, scProdCancelledId, new SelectProductTemplateRequest(tplAId, 0L))));
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(scArchivedId, scProdArchivedId, new SelectProductTemplateRequest(tplAId, 0L))));

                // 4. First selection (tplA): DESIGN(1), RM(2), OP1(3), version=1, 0 parameters copied
                ProductTemplateSelectionResponse sel1 = tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(tplAId, 0L)));
                assertEquals(1L, sel1.version());
                assertEquals(3, sel1.steps().size());
                assertEquals("DESIGN", sel1.steps().get(0).nodeType());
                assertEquals(1, sel1.steps().get(0).stepOrder());
                assertEquals("PENDING", sel1.steps().get(0).nodeStatus());
                assertNull(sel1.steps().get(0).operationId());
                assertEquals("RM", sel1.steps().get(1).nodeType());
                assertEquals(2, sel1.steps().get(1).stepOrder());
                assertEquals("PENDING", sel1.steps().get(1).nodeStatus());
                assertEquals("OPERATION", sel1.steps().get(2).nodeType());
                assertEquals(3, sel1.steps().get(2).stepOrder());
                assertEquals(op1, sel1.steps().get(2).operationId());
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_step_parameters WHERE sc_product_id = ?", Integer.class, scProdId));

                // 5. Stale version -> 409
                UUID tplBId = tplB.id();
                assertThrows(ConflictException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(tplBId, 0L))));

                // 6. Change template (tplB): old rows gone, DESIGN/RM present once, OP1(3), OP2(4), version=2
                ProductTemplateSelectionResponse sel2 = tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(tplBId, 1L)));
                assertEquals(2L, sel2.version());
                assertEquals(4, sel2.steps().size());
                assertEquals(List.of("DESIGN", "RM", "OPERATION", "OPERATION"),
                        sel2.steps().stream().map(s -> s.nodeType()).toList());
                assertEquals(List.of(1, 2, 3, 4),
                        sel2.steps().stream().map(s -> s.stepOrder()).toList());

                // 7. Re-selecting same template in ACTIVE (piece-less) is idempotent & bumps version
                try (Statement st = conn.createStatement()) {
                    st.execute("UPDATE sc_headers SET status = 'ACTIVE' WHERE id = '" + scId + "'");
                }
                ProductTemplateSelectionResponse sel3 = tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(tplBId, 2L)));
                assertEquals(3L, sel3.version());
                assertEquals(4, sel3.steps().size());

                // 8. Block change after non-PENDING piece_operation exists
                UUID pieceId = UUID.randomUUID();
                UUID opStepId = sel3.steps().get(2).id();
                try (Statement st = conn.createStatement()) {
                    st.execute("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) "
                            + "VALUES ('" + pieceId + "', '" + scId + "', '" + scProdId + "', 1, 'SC-164-001', 'IN_PRODUCTION')");
                    st.execute("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + pieceId + "', '" + opStepId + "', 1, 'OPENED')");
                }
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(tplAId, 3L))));

                // 9. Block change when operator_values exist (even if piece_operation is PENDING)
                UUID poRowId = jdbc.queryForObject(
                        "SELECT id FROM piece_operations WHERE piece_id = ?", UUID.class, pieceId);
                UUID spParamId = UUID.randomUUID();
                try (Statement st = conn.createStatement()) {
                    st.execute("UPDATE piece_operations SET status = 'PENDING' WHERE piece_id = '" + pieceId + "'");
                    st.execute("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order) "
                            + "VALUES ('" + spParamId + "', '" + scId + "', '" + scProdId + "', '" + opStepId + "', 'P164', 'OD', 'STATIC', 'NUMERIC', 1)");
                    st.execute("INSERT INTO operator_values (id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id, status, val_numeric) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + pieceId + "', '" + poRowId + "', '" + opStepId + "', '" + spParamId + "', 'DRAFT', 10.5)");
                }
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(tplAId, 3L))));

                // 9b. Block change when measurement_values exist (even with operator_values removed and piece_operation PENDING)
                try (Statement st = conn.createStatement()) {
                    st.execute("DELETE FROM operator_values WHERE sc_id = '" + scId + "'");
                    UUID qcInspId = UUID.randomUUID();
                    st.execute("INSERT INTO qc_inspections (id, sc_id, piece_id, piece_operation_id, inspector_id, decision) "
                            + "VALUES ('" + qcInspId + "', '" + scId + "', '" + pieceId + "', '" + poRowId + "', '" + userId + "', 'PASSED')");
                    st.execute("INSERT INTO measurement_values (id, sc_id, qc_inspection_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id, val_numeric, judged_target, result, recorded_by) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + qcInspId + "', '" + pieceId + "', '" + poRowId + "', '" + opStepId + "', '" + spParamId + "', 10.1, 10.0, 'PASS', '" + userId + "')");
                }
                assertThrows(BusinessRuleException.class, () -> tx.execute(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(tplAId, 3L))));

                // 10. Verify audit_logs written
                Integer audits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'size_card_product_template' AND sc_id = ?",
                        Integer.class, scId);
                assertTrue(audits != null && audits >= 3);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    @Test
    void concurrentSelectionAndTemplateApplySerializeCleanlyUnderRowLock() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_sel_race", (conn, schema) -> {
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
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DR', 'Dept R')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'SR', 'Sec R')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM Race', 'pm_r', 'hash', 'EMP-R', '" + deptId + "')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, active) "
                        + "VALUES ('" + paramId + "', 'PR', 'Len', 'STATIC', 'NUMERIC', 'mm', 10.0, TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op1 + "', 'OPR1', 'Turn', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op2 + "', 'OPR2', 'Mill', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op1 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op2 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodId + "', 'Race Valve', TRUE)");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-R', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-R', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdId + "', '" + scId + "', '" + prodId + "', 5)");
            }

            setAuthenticatedUser(userId, "PM");
            try {
                Harness h = buildHarness(ds, jdbc);
                ProcessTemplateDetailResponse tpl1 = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-R1", "Race 1", null, List.of(op1)));
                tpl1 = h.templateService().activate(tpl1.id(), new ProcessTemplateVersionRequest(tpl1.version()));

                ProcessTemplateDetailResponse tpl2 = h.templateService().create(
                        new ProcessTemplateCreateRequest("TPL-R2", "Race 2", null, List.of(op1, op2)));
                tpl2 = h.templateService().activate(tpl2.id(), new ProcessTemplateVersionRequest(tpl2.version()));

                UUID tpl1Id = tpl1.id();
                long tpl1Version = tpl1.version();
                UUID tpl2Id = tpl2.id();
                tx.executeWithoutResult(s ->
                        h.selectionService().selectTemplate(scId, scProdId, new SelectProductTemplateRequest(tpl1Id, 0L)));

                // Update tpl1 to 2 steps and race saveWithApply(tpl1) vs selectTemplate(tpl2)
                List<UUID> proposedOps = List.of(op1, op2);
                TemplateApplyPreviewResponse preview = h.applyService().preview(
                        tpl1Id, new TemplateApplyPreviewRequest(tpl1Version, proposedOps));
                ExecutorService pool = Executors.newFixedThreadPool(2);
                try {
                    CountDownLatch latch = new CountDownLatch(1);
                    Future<?> fApply = pool.submit(() -> {
                        latch.await();
                        setAuthenticatedUser(userId, "PM");
                        try {
                            h.applyService().saveWithApply(tpl1Id, new TemplateApplySaveRequest(
                                    tpl1Version, "Race 1", null, proposedOps, true, preview.previewToken()));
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
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                        return null;
                    });
                    latch.countDown();
                    fApply.get();
                    fSelect.get();
                } finally {
                    pool.shutdownNow();
                }

                // Final steps on scProdId must be consistent: exactly 1 DESIGN, 1 RM, and contiguous step_order 1..K
                List<String> nodeTypes = jdbc.queryForList(
                        "SELECT node_type FROM sc_product_template_steps WHERE sc_product_id = ? ORDER BY step_order ASC",
                        String.class, scProdId);
                assertEquals("DESIGN", nodeTypes.get(0));
                assertEquals("RM", nodeTypes.get(1));
                assertEquals(1, nodeTypes.stream().filter("DESIGN"::equals).count());
                assertEquals(1, nodeTypes.stream().filter("RM"::equals).count());
                List<Integer> orders = jdbc.queryForList(
                        "SELECT step_order FROM sc_product_template_steps WHERE sc_product_id = ? ORDER BY step_order ASC",
                        Integer.class, scProdId);
                for (int i = 0; i < orders.size(); i++) {
                    assertEquals(i + 1, orders.get(i), "step_order must be contiguous without gaps or duplicates");
                }
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    @Test
    void templateSwitchAndProductDeleteAfterDynamicValuesImportRequireConfirmAndAuditCappedAt500OnNeon()
            throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_dyn_wipe_audit", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            JsonMapper jsonMapper = JsonMapper.builder().build();

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID paramId = UUID.randomUUID();
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            UUID poId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID prod1Id = UUID.randomUUID();
            UUID prod2Id = UUID.randomUUID();
            UUID scProd1Id = UUID.randomUUID();
            UUID scProd2Id = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'DW', 'Dept Wipe')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'SW', 'Sec Wipe')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'Des Wipe', 'des_w', 'hash', 'EMP-W', '" + deptId + "')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, active) "
                        + "VALUES ('" + paramId + "', 'OD_W', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 'mm', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op1 + "', 'OPW1', 'Turning', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op2 + "', 'OPW2', 'Grinding', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op1 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op2 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prod1Id + "', 'Valve A', TRUE)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prod2Id + "', 'Valve B', TRUE)");
                st.execute("INSERT INTO purchase_orders (id, po_number, source, status, created_by) "
                        + "VALUES ('" + poId + "', 'PO-W', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-W', '" + poId + "', 'MANUAL', 'DRAFT_INTAKE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProd1Id + "', '" + scId + "', '" + prod1Id + "', 10)");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProd2Id + "', '" + scId + "', '" + prod2Id + "', 10)");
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
                Map<String, Object> detailsMap = new LinkedHashMap<>();
                if (ev.oldValue() != null) {
                    detailsMap.put("oldValue", ev.oldValue());
                }
                if (ev.newValue() != null) {
                    detailsMap.put("newValue", ev.newValue());
                }
                if (ev.reason() != null) {
                    detailsMap.put("reason", ev.reason());
                }
                String detailsJson = jsonMapper.writeValueAsString(detailsMap);
                jdbc.update(
                        "INSERT INTO audit_logs (id, sc_id, action, entity_type, entity_id, details) "
                                + "VALUES (?, ?, ?, ?, ?, ?::jsonb)",
                        UUID.randomUUID(), ev.scId(), ev.action().name(), ev.entityType(), ev.entityId(), detailsJson);
                return null;
            }).when(auditService).record(any(AuditEvent.class));

            JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(jdbcProvider);
            ProcessTemplateService tplService = new ProcessTemplateService(tplRepo, auditService, clockProvider);
            JdbcOrderRepository orderRepo = new JdbcOrderRepository(jdbcProvider);
            ProductTemplateSelectionService selectionService = new ProductTemplateSelectionService(
                    orderRepo, tplService, tplService, auditService, clockProvider);
            SizeCardProductService productService = new SizeCardProductService(
                    orderRepo, new OrderProductResolver(orderRepo, auditService), auditService, clockProvider);

            setAuthenticatedUser(userId, "PM");
            try {
                ProcessTemplateDetailResponse tpl1 = tplService.create(
                        new ProcessTemplateCreateRequest("TPL-W1", "Wipe 1", null, List.of(op1)));
                tpl1 = tplService.activate(tpl1.id(), new ProcessTemplateVersionRequest(tpl1.version()));
                ProcessTemplateDetailResponse tpl2 = tplService.create(
                        new ProcessTemplateCreateRequest("TPL-W2", "Wipe 2", null, List.of(op2)));
                tpl2 = tplService.activate(tpl2.id(), new ProcessTemplateVersionRequest(tpl2.version()));

                UUID tpl1Id = tpl1.id();
                UUID tpl2Id = tpl2.id();

                ProductTemplateSelectionResponse s1 = tx.execute(st -> selectionService.selectTemplate(
                        scId, scProd1Id, new SelectProductTemplateRequest(tpl1Id, 0L)));
                ProductTemplateSelectionResponse s2 = tx.execute(st -> selectionService.selectTemplate(
                        scId, scProd2Id, new SelectProductTemplateRequest(tpl1Id, 0L)));

                UUID opStep1 = s1.steps().stream()
                        .filter(st -> "OPERATION".equals(st.nodeType())).findFirst().orElseThrow().id();
                UUID opStep2 = s2.steps().stream()
                        .filter(st -> "OPERATION".equals(st.nodeType())).findFirst().orElseThrow().id();

                // Insert 2 dynamic values for scProd1 and 505 dynamic values for scProd2 (to verify 500-row cap)
                try (Statement st = conn.createStatement()) {
                    for (int i = 1; i <= 2; i++) {
                        UUID spParamId = UUID.randomUUID();
                        st.execute("INSERT INTO sc_product_step_parameters "
                                + "(id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order) "
                                + "VALUES ('" + spParamId + "', '" + scId + "', '" + scProd1Id + "', '" + opStep1
                                + "', 'OD_" + i + "', 'Outer Dia " + i + "', 'DYNAMIC', 'NUMERIC', " + i + ")");
                        st.execute("INSERT INTO sc_product_dynamic_values "
                                + "(id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProd1Id + "', '" + opStep1
                                + "', '" + spParamId + "', 10.0, 12.0, 11.0, '" + userId + "')");
                    }
                    for (int i = 1; i <= 505; i++) {
                        UUID spParamId = UUID.randomUUID();
                        st.execute("INSERT INTO sc_product_step_parameters "
                                + "(id, sc_id, sc_product_id, snapshot_step_id, code, name, kind, data_type, param_order) "
                                + "VALUES ('" + spParamId + "', '" + scId + "', '" + scProd2Id + "', '" + opStep2
                                + "', 'CAP_" + i + "', 'Cap Param " + i + "', 'DYNAMIC', 'NUMERIC', " + i + ")");
                        st.execute("INSERT INTO sc_product_dynamic_values "
                                + "(id, sc_id, sc_product_id, snapshot_step_id, step_parameter_id, min_value, max_value, target_value, updated_by) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + scId + "', '" + scProd2Id + "', '" + opStep2
                                + "', '" + spParamId + "', 1.0, 3.0, 2.0, '" + userId + "')");
                    }
                }

                // 1. Template switch on scProd1 without confirm flag -> 409 naming count (2)
                ConflictException tplConflict = assertThrows(ConflictException.class, () -> tx.execute(st ->
                        selectionService.selectTemplate(scId, scProd1Id, new SelectProductTemplateRequest(tpl2Id, 1L))));
                assertTrue(tplConflict.getMessage().contains("2 imported dynamic value(s)"));

                // 2. Template switch on scProd1 WITH confirmOverwriteDynamicValues=true -> succeeds, wipes, writes audit
                ProductTemplateSelectionResponse switched = tx.execute(st -> selectionService.selectTemplate(
                        scId, scProd1Id, new SelectProductTemplateRequest(tpl2Id, 1L, true)));
                assertEquals(tpl2Id, switched.selectedTemplate().templateId());
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_dynamic_values WHERE sc_product_id = ?",
                        Integer.class, scProd1Id));
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_step_parameters WHERE sc_product_id = ?",
                        Integer.class, scProd1Id));

                String switchAuditJson = jdbc.queryForObject(
                        "SELECT details::text FROM audit_logs WHERE entity_type = 'sc_product_dynamic_values' AND entity_id = ?",
                        String.class, scProd1Id.toString());
                JsonNode switchOld = jsonMapper.readTree(switchAuditJson).get("oldValue");
                assertEquals(2, switchOld.get("totalDeletedCount").asInt());
                assertEquals(2, switchOld.get("storedRowCount").asInt());
                assertEquals(false, switchOld.get("truncated").asBoolean());
                assertEquals(2, switchOld.get("deletedValues").size());
                assertEquals("OPW1", switchOld.get("deletedValues").get(0).get("operationCode").asString());
                assertEquals("Outer Dia 1", switchOld.get("deletedValues").get(0).get("parameter").asString());

                // 3. Delete product on scProd2 without confirm flag -> 409 naming count (505)
                ConflictException delConflict = assertThrows(ConflictException.class, () -> tx.execute(st -> {
                    productService.deleteProduct(scId, scProd2Id, 1L, false);
                    return null;
                }));
                assertTrue(delConflict.getMessage().contains("505 imported dynamic value(s)"));

                // 4. Delete product on scProd2 WITH confirmOverwriteDynamicValues=true -> wipes + audit capped at 500 with real total 505
                tx.executeWithoutResult(st -> productService.deleteProduct(scId, scProd2Id, 1L, true));
                assertEquals(0, jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_dynamic_values WHERE sc_product_id = ?",
                        Integer.class, scProd2Id));

                String delAuditJson = jdbc.queryForObject(
                        "SELECT details::text FROM audit_logs WHERE entity_type = 'sc_product_dynamic_values' AND entity_id = ?",
                        String.class, scProd2Id.toString());
                JsonNode delOld = jsonMapper.readTree(delAuditJson).get("oldValue");
                assertEquals(505, delOld.get("totalDeletedCount").asInt());
                assertEquals(500, delOld.get("storedRowCount").asInt());
                assertEquals(true, delOld.get("truncated").asBoolean());
                assertEquals(500, delOld.get("deletedValues").size());
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private static Harness buildHarness(DataSource ds, JdbcTemplate jdbc) {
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

        JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(jdbcProvider);
        JdbcTemplateApplyRepository applyRepo = new JdbcTemplateApplyRepository(jdbcProvider);
        @SuppressWarnings("unchecked")
        ObjectProvider<PlatformTransactionManager> txProvider = mock(ObjectProvider.class);
        when(txProvider.getIfAvailable()).thenReturn(new DataSourceTransactionManager(ds));
        TemplateApplyService applyService = new TemplateApplyService(tplRepo, applyRepo, auditService, clockProvider, txProvider);
        ProcessTemplateService templateService = new ProcessTemplateService(tplRepo, auditService, clockProvider);

        JdbcOrderRepository orderRepo = new JdbcOrderRepository(jdbcProvider);
        ProductTemplateSelectionService selectionService = new ProductTemplateSelectionService(
                orderRepo, templateService, templateService, auditService, clockProvider);
        return new Harness(templateService, applyService, selectionService);
    }

    private static void setAuthenticatedUser(UUID userId, String role) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "EMP-" + role, List.of(role), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private record Harness(
            ProcessTemplateService templateService,
            TemplateApplyService applyService,
            ProductTemplateSelectionService selectionService) {
    }
}
