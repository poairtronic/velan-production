package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.TemplateApplyService;
import com.velan.production.engineering.internal.domain.InProgressProductSnapshot;
import com.velan.production.engineering.internal.domain.TemplateApplyOutcome;
import com.velan.production.engineering.internal.domain.TemplateApplyVerdict;
import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcTemplateApplyRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TemplateApplyIntegrationTests {

    @Test
    void applyEngineUpdatesApplicableSkipsConflictingExcludesCompletedAndHandles500Products() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_tpl_apply_15_4_test", (conn, schema) -> {
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID paramId = UUID.randomUUID();
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            UUID op3 = UUID.randomUUID();
            UUID op4 = UUID.randomUUID();
            UUID op5 = UUID.randomUUID();
            UUID opNew = UUID.randomUUID();
            UUID tplId = UUID.randomUUID();
            UUID prodId = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D1', 'Dept 1')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'S1', 'Sec 1')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM', 'pm1', 'hash', 'EMP-PM', '" + deptId + "')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, active) "
                        + "VALUES ('" + paramId + "', 'P1', 'Dim', 'STATIC', 'NUMERIC', 'mm', 10.0, TRUE)");
                for (var entry : List.of(
                        new Object[]{op1, "OP1"}, new Object[]{op2, "OP2"}, new Object[]{op3, "OP3"},
                        new Object[]{op4, "OP4"}, new Object[]{op5, "OP5"}, new Object[]{opNew, "OPNEW"})) {
                    st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                            + "VALUES ('" + entry[0] + "', '" + entry[1] + "', '" + entry[1] + "', '" + secId + "', 'IN_HOUSE', TRUE)");
                    st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + entry[0] + "', '" + paramId + "', 1)");
                }
                st.execute("INSERT INTO process_templates (id, code, name, status, active, version) "
                        + "VALUES ('" + tplId + "', 'TPL-1', 'APG Flow', 'ACTIVE', TRUE, 1)");
                List<UUID> initOps = List.of(op1, op2, op3, op4, op5);
                for (int i = 0; i < initOps.size(); i++) {
                    st.execute("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) "
                            + "VALUES ('" + UUID.randomUUID() + "', '" + tplId + "', " + (i + 1) + ", 'OPERATION', '" + initOps.get(i) + "')");
                }
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + prodId + "', 'APG', TRUE)");
            }

            // 1. Product A: steps 1-4 completed, step 5 pending (also has DESIGN and RM nodes at step_order 1, 2)
            UUID scA = insertSc(jdbc, "SC-A", "ACTIVE", userId);
            UUID spA = insertScProduct(jdbc, scA, prodId);
            UUID pieceA = insertPiece(jdbc, scA, spA, "SC-A-APG-001", "IN_PRODUCTION");
            insertProductFlowWithDesignRm(jdbc, scA, spA, tplId, List.of(op1, op2, op3, op4, op5), pieceA, 4);

            // 2. Product B: completed (all pieces COMPLETED) -> must be excluded from preview/apply
            UUID scB = insertSc(jdbc, "SC-B", "ACTIVE", userId);
            UUID spB = insertScProduct(jdbc, scB, prodId);
            UUID pieceB = insertPiece(jdbc, scB, spB, "SC-B-APG-001", "COMPLETED");
            insertProductFlowWithDesignRm(jdbc, scB, spB, tplId, List.of(op1, op2, op3, op4, op5), pieceB, 5);

            // 3. Product C: not started -> full replace
            UUID scC = insertSc(jdbc, "SC-C", "DRAFT_INTAKE", userId);
            UUID spC = insertScProduct(jdbc, scC, prodId);
            insertProductFlowWithDesignRm(jdbc, scC, spC, tplId, List.of(op1, op2, op3, op4, op5), null, 0);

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
                TemplateApplyService service = new TemplateApplyService(
                        tplRepo, applyRepo, auditService, clockProvider, txProvider);

                // Proposed edit: insert opNew between op2 and op3 -> SC-A SKIPPED, SC-C APPLICABLE, SC-B excluded
                List<UUID> proposed1 = List.of(op1, op2, opNew, op3, op4, op5);
                TemplateApplyPreviewResponse preview = service.preview(
                        tplId, new TemplateApplyPreviewRequest(1L, proposed1));
                assertEquals(2, preview.totalCount());
                assertEquals(1, preview.applicableCount());
                assertEquals(1, preview.skippedCount());
                assertEquals(TemplateApplyVerdict.SKIPPED, preview.items().get(0).verdict());
                org.junit.jupiter.api.Assertions.assertTrue(
                        preview.items().get(0).reason() != null && !preview.items().get(0).reason().isBlank());
                assertEquals(TemplateApplyVerdict.APPLICABLE, preview.items().get(1).verdict());

                TemplateApplyReportResponse report = service.saveWithApply(
                        tplId, new TemplateApplySaveRequest(1L, "APG Flow", null, proposed1, true, preview.previewToken()));
                assertEquals(1, report.updatedCount());
                assertEquals(1, report.skippedCount());
                assertEquals(0, report.failedCount());
                assertNotNull(service.getReport(tplId, report.reportId()));

                // Verify SC-C now has 6 OPERATION steps + 2 DESIGN/RM steps = 8 steps
                Integer scCStepCount = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM sc_product_template_steps WHERE sc_product_id = ?",
                        Integer.class, spC);
                assertEquals(8, scCStepCount);

                // Verify 500-product batch load returns in 2 queries (tested functionally with 500 sc_products)
                for (int i = 0; i < 498; i++) {
                    UUID scX = insertSc(jdbc, "SC-VOL-" + i, "ACTIVE", userId);
                    UUID spX = insertScProduct(jdbc, scX, prodId);
                    insertProductFlowWithDesignRm(jdbc, scX, spX, tplId, List.of(op1, op2), null, 0);
                }
                List<InProgressProductSnapshot> all500 = applyRepo.findInProgressProductsForTemplate(tplId);
                assertEquals(500, all500.size());
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private static UUID insertSc(JdbcTemplate jdbc, String scNum, String status, UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, ?, 'MANUAL', ?, ?)",
                id, scNum, status, userId);
        return id;
    }

    private static UUID insertScProduct(JdbcTemplate jdbc, UUID scId, UUID prodId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 1)",
                id, scId, prodId);
        return id;
    }

    private static UUID insertPiece(JdbcTemplate jdbc, UUID scId, UUID scProdId, String serial, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO pieces (id, sc_id, sc_product_id, serial_number, status) VALUES (?, ?, ?, ?, ?)",
                id, scId, scProdId, serial, status);
        return id;
    }

    private static void insertProductFlowWithDesignRm(
            JdbcTemplate jdbc, UUID scId, UUID scProdId, UUID tplId, List<UUID> ops, UUID pieceId, int completedCount) {
        int order = 1;
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type) "
                + "VALUES (?, ?, ?, ?, ?, 'DESIGN')", UUID.randomUUID(), scId, scProdId, tplId, order++);
        jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type) "
                + "VALUES (?, ?, ?, ?, ?, 'RM')", UUID.randomUUID(), scId, scProdId, tplId, order++);
        for (int i = 0; i < ops.size(); i++) {
            UUID stepId = UUID.randomUUID();
            jdbc.update("INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, source_template_id, step_order, node_type, operation_id) "
                    + "VALUES (?, ?, ?, ?, ?, 'OPERATION', ?)", stepId, scId, scProdId, tplId, order++, ops.get(i));
            if (pieceId != null) {
                String poStatus = (i < completedCount) ? "PASSED" : "PENDING";
                jdbc.update("INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, attempt_no, status) "
                        + "VALUES (?, ?, ?, ?, 1, ?)", UUID.randomUUID(), scId, pieceId, stepId, poStatus);
            }
        }
    }

    private static void setAuthenticatedUser(UUID userId) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "pm1", List.of("PM"), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }
}
