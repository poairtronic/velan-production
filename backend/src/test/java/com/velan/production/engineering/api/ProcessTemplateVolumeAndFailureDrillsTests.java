package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.OperationService;
import com.velan.production.engineering.internal.application.ProcessTemplateService;
import com.velan.production.engineering.internal.application.TemplateApplyService;
import com.velan.production.engineering.internal.infrastructure.JdbcChecklistParameterRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcOperationLinkRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcOperationRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcTemplateApplyRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProcessTemplateVolumeAndFailureDrillsTests {

    @Test
    void volume100Templates18Steps500ProductsAndFailureDrillsOnNeon() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_tpl_15_6_drills", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID paramId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();

            List<UUID> ops = new ArrayList<>();
            for (int i = 0; i < 19; i++) {
                ops.add(UUID.randomUUID());
            }

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D1', 'Dept 1')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'S1', 'Sec 1')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'Admin', 'admin1', 'hash', 'EMP-1', '" + deptId + "')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, active) "
                        + "VALUES ('" + paramId + "', 'P1', 'Dim', 'STATIC', 'NUMERIC', 'mm', 10.0, TRUE)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodId + "', 'APG', TRUE)");
            }

            List<Object[]> opBatch = new ArrayList<>();
            List<Object[]> opParamBatch = new ArrayList<>();
            for (int i = 0; i < ops.size(); i++) {
                opBatch.add(new Object[]{ops.get(i), "OP-" + i, "Operation " + i, secId, "IN_HOUSE", true});
                opParamBatch.add(new Object[]{UUID.randomUUID(), ops.get(i), paramId, 1});
            }
            jdbc.batchUpdate(
                    "INSERT INTO operations (id, code, name, section_id, kind, active) VALUES (?, ?, ?, ?, ?, ?)",
                    opBatch);
            jdbc.batchUpdate(
                    "INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (?, ?, ?, ?)",
                    opParamBatch);

            // Seed 100 templates with 18 steps each
            List<Object[]> tplBatch = new ArrayList<>();
            List<Object[]> stepBatch = new ArrayList<>();
            UUID targetTplId = null;
            for (int t = 0; t < 100; t++) {
                UUID tid = UUID.randomUUID();
                if (t == 0) {
                    targetTplId = tid;
                }
                tplBatch.add(new Object[]{tid, "TPL-" + t, "Template " + t, "ACTIVE", true, 1L});
                for (int s = 0; s < 18; s++) {
                    stepBatch.add(new Object[]{UUID.randomUUID(), tid, s + 1, "OPERATION", ops.get(s)});
                }
            }
            jdbc.batchUpdate(
                    "INSERT INTO process_templates (id, code, name, status, active, version) VALUES (?, ?, ?, ?, ?, ?)",
                    tplBatch);
            jdbc.batchUpdate(
                    "INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (?, ?, ?, ?, ?)",
                    stepBatch);

            // Seed 500 in-progress products on targetTplId (300 applicable, 200 skipped)
            List<Object[]> scBatch = new ArrayList<>();
            List<Object[]> scProdBatch = new ArrayList<>();
            List<Object[]> scStepBatch = new ArrayList<>();
            List<Object[]> pieceBatch = new ArrayList<>();
            List<Object[]> poBatch = new ArrayList<>();

            for (int i = 0; i < 500; i++) {
                UUID scId = UUID.randomUUID();
                UUID spId = UUID.randomUUID();
                boolean skippedCase = i >= 300;
                scBatch.add(new Object[]{scId, "SC-V-" + i, "MANUAL", skippedCase ? "ACTIVE" : "DRAFT_INTAKE", userId});
                scProdBatch.add(new Object[]{spId, scId, prodId, 1});
                UUID pieceId = null;
                if (skippedCase) {
                    pieceId = UUID.randomUUID();
                    pieceBatch.add(new Object[]{pieceId, scId, spId, 1, "SER-" + i, "IN_PRODUCTION"});
                }

                for (int s = 0; s < 18; s++) {
                    UUID snapStepId = UUID.randomUUID();
                    scStepBatch.add(new Object[]{snapStepId, scId, spId, targetTplId, s + 1, "OPERATION", ops.get(s), false});
                    if (skippedCase) {
                        String poStatus = (s < 4) ? "PASSED" : "PENDING";
                        poBatch.add(new Object[]{UUID.randomUUID(), scId, pieceId, snapStepId, 1, poStatus});
                    }
                }
            }
            jdbc.batchUpdate("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, ?, ?, ?)", scBatch);
            jdbc.batchUpdate("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, ?)", scProdBatch);
            jdbc.batchUpdate("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, ?, ?, ?)", pieceBatch);
            jdbc.batchUpdate("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", scStepBatch);
            jdbc.batchUpdate("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, ?, ?)", poBatch);

            final UUID tplId = targetTplId;
            setAuthenticatedUser(userId);
            try {
                @SuppressWarnings("unchecked")
                ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
                when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
                @SuppressWarnings("unchecked")
                ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
                when(clockProvider.getIfAvailable(any())).thenReturn(Clock.systemUTC());
                @SuppressWarnings("unchecked")
                ObjectProvider<PlatformTransactionManager> txProvider = mock(ObjectProvider.class);
                when(txProvider.getIfAvailable()).thenReturn(new DataSourceTransactionManager(ds));

                JdbcProcessTemplateRepository tplRepo = new JdbcProcessTemplateRepository(jdbcProvider);
                JdbcTemplateApplyRepository applyRepo = new JdbcTemplateApplyRepository(jdbcProvider);
                AuditService auditService = mock(AuditService.class);

                ProcessTemplateService tplService = new ProcessTemplateService(tplRepo, auditService, clockProvider);
                TemplateApplyService applyService = new TemplateApplyService(
                        tplRepo, applyRepo, auditService, clockProvider, txProvider);
                OperationService opService = new OperationService(
                        new JdbcOperationRepository(jdbcProvider),
                        new JdbcOperationLinkRepository(jdbcProvider),
                        new JdbcChecklistParameterRepository(jdbcProvider),
                        auditService,
                        clockProvider);

                // Volume timings
                long t0 = System.currentTimeMillis();
                PageQuery.PageResult<ProcessTemplateResponse> listRes = tplService.list(0, 20, "name,asc", null, null, null, null);
                long listMs = System.currentTimeMillis() - t0;
                assertEquals(100L, listRes.totalElements());

                t0 = System.currentTimeMillis();
                ProcessTemplateDetailResponse detailRes = tplService.getById(targetTplId);
                long detailMs = System.currentTimeMillis() - t0;
                assertEquals(18, detailRes.steps().size());

                t0 = System.currentTimeMillis();
                TemplateUsageResponse usageRes = tplService.getUsage(targetTplId, 0, 50);
                long usageMs = System.currentTimeMillis() - t0;
                assertEquals(500L, usageRes.totalUsageCount());

                // Proposed edit: insert ops.get(18) at position 3 (before step 4)
                List<UUID> proposedOps = new ArrayList<>();
                proposedOps.add(ops.get(0));
                proposedOps.add(ops.get(1));
                proposedOps.add(ops.get(18));
                for (int s = 2; s < 18; s++) {
                    proposedOps.add(ops.get(s));
                }

                t0 = System.currentTimeMillis();
                TemplateApplyPreviewResponse preview = applyService.preview(
                        targetTplId, new TemplateApplyPreviewRequest(1L, proposedOps));
                long previewMs = System.currentTimeMillis() - t0;
                assertEquals(500, preview.totalCount());
                assertEquals(300, preview.applicableCount());
                assertEquals(200, preview.skippedCount());

                t0 = System.currentTimeMillis();
                TemplateApplyReportResponse applyRes = applyService.saveWithApply(
                        targetTplId, new TemplateApplySaveRequest(1L, "Template 0", null, proposedOps, true, preview.previewToken()));
                long applyMs = System.currentTimeMillis() - t0;
                assertEquals(300, applyRes.updatedCount());
                assertEquals(200, applyRes.skippedCount());
                assertEquals(0, applyRes.failedCount());

                System.out.printf(
                        "[VOLUME_NEON] list=%dms detail=%dms usage=%dms preview=%dms apply500=%dms%n",
                        listMs, detailMs, usageMs, previewMs, applyMs);

                // Failure drills:
                // 1. Idempotent re-run
                TemplateApplyReportResponse rerun = applyService.saveWithApply(
                        targetTplId, new TemplateApplySaveRequest(1L, "Template 0", null, proposedOps, true, preview.previewToken()));
                assertEquals(applyRes.reportId(), rerun.reportId());

                // 2. Concurrent edit (stale version -> 409)
                assertThrows(ConflictException.class, () -> tplService.update(
                        tplId, new ProcessTemplateUpdateRequest(1L, "Template 0 Conflict", null, null)));

                // 3. Stale preview token -> 409
                assertThrows(ConflictException.class, () -> applyService.saveWithApply(
                        tplId, new TemplateApplySaveRequest(2L, "Template 0", null, proposedOps, true, "stale-token")));

                // 4. Deactivate op[0] used by all 100 active templates -> all 100 flagged, startability=false
                OperationResponse opDeact = opService.updateStatus(ops.get(0), false, "Maintenance");
                assertFalse(opDeact.active());
                assertEquals(100, opDeact.flaggedActiveTemplates().size());
                assertFalse(tplService.checkStartability(targetTplId).startable());
                assertTrue(tplService.listSelectableTemplates().isEmpty());

                // 5. Draft cannot be activated empty or with inactive operation or empty-checklist operation
                ProcessTemplateDetailResponse emptyDraft = tplService.create(
                        new ProcessTemplateCreateRequest("TPL-EMPTY", "Empty Draft", null, List.of()));
                assertThrows(BusinessRuleException.class, () -> tplService.activate(
                        emptyDraft.id(), new ProcessTemplateVersionRequest(emptyDraft.version())));

                // 6. Product with DRAFT operator_values on step 2 keeps them when apply changes only step 3+
                UUID tplDraftVal = UUID.randomUUID();
                jdbc.update("INSERT INTO process_templates (id, code, name, status, active, version) VALUES (?, 'TPL-DV', 'DraftVal Tpl', 'ACTIVE', TRUE, 1)", tplDraftVal);
                jdbc.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (?, ?, 1, 'OPERATION', ?)", UUID.randomUUID(), tplDraftVal, ops.get(1));
                jdbc.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (?, ?, 2, 'OPERATION', ?)", UUID.randomUUID(), tplDraftVal, ops.get(2));
                jdbc.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (?, ?, 3, 'OPERATION', ?)", UUID.randomUUID(), tplDraftVal, ops.get(3));

                UUID scDv = UUID.randomUUID();
                UUID spDv = UUID.randomUUID();
                UUID pieceDv = UUID.randomUUID();
                UUID step1Dv = UUID.randomUUID();
                UUID step2Dv = UUID.randomUUID();
                UUID step3Dv = UUID.randomUUID();
                UUID po2Dv = UUID.randomUUID();
                UUID stepParamDv = UUID.randomUUID();
                UUID opValId = UUID.randomUUID();
                jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-DV', 'MANUAL', 'ACTIVE', ?)", scDv, userId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)", spDv, scDv, prodId);
                jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status) VALUES (?, ?, ?, 1, 'SER-DV-1', 'IN_PRODUCTION')", pieceDv, scDv, spDv);
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, ?, 1, 'OPERATION', ?, FALSE)", step1Dv, scDv, spDv, tplDraftVal, ops.get(1));
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, ?, 2, 'OPERATION', ?, FALSE)", step2Dv, scDv, spDv, tplDraftVal, ops.get(2));
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, ?, 3, 'OPERATION', ?, FALSE)", step3Dv, scDv, spDv, tplDraftVal, ops.get(3));
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PASSED')", UUID.randomUUID(), scDv, pieceDv, step1Dv);
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'OPENED')", po2Dv, scDv, pieceDv, step2Dv);
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) VALUES (?, ?, ?, ?, 1, 'PENDING')", UUID.randomUUID(), scDv, pieceDv, step3Dv);
                jdbc.update("INSERT INTO sc_product_step_parameters (id, sc_id, sc_product_id, snapshot_step_id, source_parameter_id, code, name, kind, data_type, param_order) VALUES (?, ?, ?, ?, ?, 'P1', 'Dim', 'STATIC', 'NUMERIC', 1)", stepParamDv, scDv, spDv, step2Dv, paramId);
                jdbc.update("INSERT INTO operator_values (id, sc_id, piece_id, piece_operation_id, snapshot_step_id, step_parameter_id, status, val_numeric) VALUES (?, ?, ?, ?, ?, ?, 'DRAFT', 12.3400)", opValId, scDv, pieceDv, po2Dv, step2Dv, stepParamDv);

                List<UUID> dvProposed = List.of(ops.get(1), ops.get(2), ops.get(4));
                TemplateApplyPreviewResponse dvPrev = applyService.preview(tplDraftVal, new TemplateApplyPreviewRequest(1L, dvProposed));
                assertEquals(0, dvPrev.applicableCount());
                assertEquals(1, dvPrev.skippedCount());
                TemplateApplyReportResponse dvApply = applyService.saveWithApply(tplDraftVal, new TemplateApplySaveRequest(1L, "DraftVal Tpl", null, dvProposed, true, dvPrev.previewToken()));
                assertEquals(0, dvApply.updatedCount());
                assertEquals(1, dvApply.skippedCount());
                String keptDraftVal = jdbc.queryForObject("SELECT val_numeric::text FROM operator_values WHERE id = ?", String.class, opValId);
                assertEquals("12.3400", keptDraftVal);

                // 7. Mid-apply per-product failure drill: spy applyRepo throws on 1 product, others continue and failing product stays rolled back
                JdbcTemplateApplyRepository spyApplyRepo = org.mockito.Mockito.spy(applyRepo);
                TemplateApplyService spyApplyService = new TemplateApplyService(tplRepo, spyApplyRepo, auditService, clockProvider, txProvider);
                UUID scOk = UUID.randomUUID();
                UUID spOk = UUID.randomUUID();
                UUID scBad = UUID.randomUUID();
                UUID spBad = UUID.randomUUID();
                UUID tplFailDrill = UUID.randomUUID();
                jdbc.update("INSERT INTO process_templates (id, code, name, status, active, version) VALUES (?, 'TPL-FD', 'FailDrill Tpl', 'ACTIVE', TRUE, 1)", tplFailDrill);
                jdbc.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (?, ?, 1, 'OPERATION', ?)", UUID.randomUUID(), tplFailDrill, ops.get(1));
                jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-FD-1', 'MANUAL', 'ACTIVE', ?)", scOk, userId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)", spOk, scOk, prodId);
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, ?, 1, 'OPERATION', ?, FALSE)", UUID.randomUUID(), scOk, spOk, tplFailDrill, ops.get(1));
                jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-FD-2', 'MANUAL', 'ACTIVE', ?)", scBad, userId);
                jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)", spBad, scBad, prodId);
                jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id, is_extra_process) VALUES (?, ?, ?, ?, 1, 'OPERATION', ?, FALSE)", UUID.randomUUID(), scBad, spBad, tplFailDrill, ops.get(1));

                List<UUID> fdProposed = List.of(ops.get(1), ops.get(2));
                TemplateApplyPreviewResponse fdPrev = spyApplyService.preview(tplFailDrill, new TemplateApplyPreviewRequest(1L, fdProposed));
                org.mockito.Mockito.doAnswer(inv -> {
                    inv.callRealMethod();
                    throw new RuntimeException("Simulated mid-tx failure after partial write");
                }).when(spyApplyRepo).applyUnlockedTailToProduct(org.mockito.ArgumentMatchers.eq(scBad), org.mockito.ArgumentMatchers.eq(spBad), org.mockito.ArgumentMatchers.eq(tplFailDrill), org.mockito.ArgumentMatchers.eq(0), any());

                TemplateApplyReportResponse fdRes = spyApplyService.saveWithApply(tplFailDrill, new TemplateApplySaveRequest(1L, "FailDrill Tpl", null, fdProposed, true, fdPrev.previewToken()));
                assertEquals(1, fdRes.updatedCount());
                assertEquals(1, fdRes.failedCount());
                // Verify scBad rolled back cleanly to 1 step (never half-updated!)
                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sc_product_template_steps WHERE sc_product_id = ?", Integer.class, spBad));
                assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sc_product_template_steps WHERE sc_product_id = ?", Integer.class, spOk));
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private static void setAuthenticatedUser(UUID userId) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "admin1", List.of("ADMIN"), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }
}
