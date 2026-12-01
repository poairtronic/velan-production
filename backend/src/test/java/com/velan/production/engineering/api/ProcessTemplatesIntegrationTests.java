package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ProcessTemplateService;
import com.velan.production.engineering.internal.domain.ProcessTemplateStatus;
import com.velan.production.engineering.internal.infrastructure.JdbcProcessTemplateRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.shared.security.AuthenticatedUser;
import java.sql.Statement;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProcessTemplatesIntegrationTests {

    @Test
    void fullCrudStepMutationsEditSafetyAndAuditWorkOnMigratedSchema() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_tpl_15_3_test", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            UUID deptId = UUID.randomUUID();
            UUID secId = UUID.randomUUID();
            UUID userId = UUID.randomUUID();
            UUID paramId = UUID.randomUUID();
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            UUID opInactive = UUID.randomUUID();
            UUID productId = UUID.randomUUID();
            UUID scId = UUID.randomUUID();
            UUID scProdId = UUID.randomUUID();

            try (Statement st = conn.createStatement()) {
                st.execute("INSERT INTO departments (id, code, name) VALUES ('" + deptId + "', 'D1', 'Dept 1')");
                st.execute("INSERT INTO sections (id, code, name) VALUES ('" + secId + "', 'S1', 'Sec 1')");
                st.execute("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) "
                        + "VALUES ('" + userId + "', 'PM User', 'pm1', 'hash', 'EMP-PM', '" + deptId + "')");
                st.execute("INSERT INTO parameters (id, code, name, kind, data_type, unit, expected_numeric, active) "
                        + "VALUES ('" + paramId + "', 'P1', 'Length', 'STATIC', 'NUMERIC', 'mm', 10.0, TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op1 + "', 'OP1', 'Cutting', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + op2 + "', 'OP2', 'Grinding', '" + secId + "', 'IN_HOUSE', TRUE)");
                st.execute("INSERT INTO operations (id, code, name, section_id, kind, active) "
                        + "VALUES ('" + opInactive + "', 'OP3', 'Old Op', '" + secId + "', 'IN_HOUSE', FALSE)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op1 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) "
                        + "VALUES ('" + UUID.randomUUID() + "', '" + op2 + "', '" + paramId + "', 1)");
                st.execute("INSERT INTO products (id, name, active) VALUES ('" + productId + "', 'APG', TRUE)");
                st.execute("INSERT INTO sc_headers (id, sc_number, source, status, created_by) "
                        + "VALUES ('" + scId + "', 'SC-100', 'MANUAL', 'ACTIVE', '" + userId + "')");
                st.execute("INSERT INTO sc_products (id, sc_id, product_id, quantity) "
                        + "VALUES ('" + scProdId + "', '" + scId + "', '" + productId + "', 5)");
            }

            setAuthenticatedUser(userId);
            try {
                @SuppressWarnings("unchecked")
                ObjectProvider<JdbcTemplate> jdbcProvider = mock(ObjectProvider.class);
                when(jdbcProvider.getIfAvailable()).thenReturn(jdbc);
                @SuppressWarnings("unchecked")
                ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
                when(clockProvider.getIfAvailable(org.mockito.ArgumentMatchers.any())).thenReturn(Clock.systemUTC());

                JdbcProcessTemplateRepository repo = new JdbcProcessTemplateRepository(jdbcProvider);
                AuditService auditService = mock(AuditService.class);
                ProcessTemplateService service = new ProcessTemplateService(repo, auditService, clockProvider);

                // 1. Create empty draft (0 steps), verify DRAFT + active=false + cannot be started
                ProcessTemplateDetailResponse created = service.create(
                        new ProcessTemplateCreateRequest("TPL-APG", "APG Jet Press", "Main flow", List.of()));
                assertEquals(ProcessTemplateStatus.DRAFT, created.status());
                assertEquals(false, created.active());
                assertEquals(false, service.checkStartability(created.id()).startable());
                assertThrows(BusinessRuleException.class,
                        () -> service.activate(created.id(), new ProcessTemplateVersionRequest(created.version())));

                // 1b. Operation with empty checklist cannot be added or activated
                UUID emptyOp = UUID.randomUUID();
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind, active) VALUES (?, 'OP-EMPTY', 'Empty Op', ?, 'IN_HOUSE', TRUE)", emptyOp, secId);
                assertThrows(BusinessRuleException.class, () -> service.addStep(
                        created.id(), new ProcessTemplateStepAddRequest(created.version(), emptyOp, null)));
                UUID emptyChecklistDraftId = UUID.randomUUID();
                jdbc.update("INSERT INTO process_templates (id, code, name, status, active, version) VALUES (?, 'TPL-EC', 'Empty Checklist Draft', 'DRAFT', FALSE, 0)", emptyChecklistDraftId);
                jdbc.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (?, ?, 1, 'OPERATION', ?)", UUID.randomUUID(), emptyChecklistDraftId, emptyOp);
                assertThrows(BusinessRuleException.class, () -> service.activate(
                        emptyChecklistDraftId, new ProcessTemplateVersionRequest(0L)));

                // 2. Add steps (including repeated op1)
                ProcessTemplateDetailResponse s1Added = service.addStep(
                        created.id(), new ProcessTemplateStepAddRequest(created.version(), op1, null));
                ProcessTemplateDetailResponse s2Added = service.addStep(
                        created.id(), new ProcessTemplateStepAddRequest(s1Added.version(), op2, null));
                ProcessTemplateDetailResponse s3Added = service.addStep(
                        created.id(), new ProcessTemplateStepAddRequest(s2Added.version(), op1, 2));
                assertEquals(List.of("OP1", "OP1", "OP2"),
                        s3Added.steps().stream().map(ProcessTemplateStepResponse::operationCode).toList());

                // 3. Activate
                ProcessTemplateDetailResponse active = service.activate(
                        created.id(), new ProcessTemplateVersionRequest(s3Added.version()));
                assertEquals(ProcessTemplateStatus.ACTIVE, active.status());

                // 4. Simulate an existing product snapshot referencing this template
                UUID snapStepId = UUID.randomUUID();
                jdbc.update(
                        "INSERT INTO sc_product_template_steps "
                                + "(id, sc_id, sc_product_id, source_template_id, source_template_step_id, step_order, node_type, operation_id) "
                                + "VALUES (?, ?, ?, ?, ?, 1, 'OPERATION', ?)",
                        snapStepId, scId, scProdId, active.id(), active.steps().getFirst().id(), op1);

                // 5. Once in-progress product uses this template, plain step edits are blocked (409) while name/description edits stay allowed
                assertThrows(ConflictException.class, () -> service.replaceSteps(
                        active.id(), new ProcessTemplateStepsReplaceRequest(active.version(), List.of(op2))));
                assertThrows(ConflictException.class, () -> service.addStep(
                        active.id(), new ProcessTemplateStepAddRequest(active.version(), op2, null)));
                assertThrows(ConflictException.class, () -> service.reorderSteps(
                        active.id(), new ProcessTemplateStepsReorderRequest(active.version(), active.steps().stream().map(ProcessTemplateStepResponse::id).toList())));
                assertThrows(ConflictException.class, () -> service.replaceStepOperation(
                        active.id(), active.steps().getFirst().id(), new ProcessTemplateStepReplaceOperationRequest(active.version(), op2)));
                assertThrows(ConflictException.class, () -> service.removeStep(
                        active.id(), active.steps().getFirst().id(), active.version()));
                assertThrows(ConflictException.class, () -> service.update(
                        active.id(), new ProcessTemplateUpdateRequest(active.version(), "APG Jet Press", null, List.of(op2))));

                // Name/description-only edit (operationIds == null) stays allowed and leaves sc_product_template_steps untouched
                ProcessTemplateDetailResponse renamed = service.update(
                        active.id(), new ProcessTemplateUpdateRequest(active.version(), "APG Jet Press V2", "Updated desc", null));
                assertEquals("APG Jet Press V2", renamed.name());

                UUID snapOpAfter = jdbc.queryForObject(
                        "SELECT operation_id FROM sc_product_template_steps WHERE id = ?",
                        UUID.class,
                        snapStepId);
                assertEquals(op1, snapOpAfter, "Existing product snapshot must remain untouched");

                // 6. Stale version conflict
                assertThrows(ConflictException.class, () -> service.update(
                        active.id(), new ProcessTemplateUpdateRequest(active.version(), "Renamed", null, null)));

                // 7. Paged list returns usageCount = 1, stepCount = 3
                PageQuery.PageResult<ProcessTemplateResponse> page = service.list(
                        0, 20, "name,asc", null, null, null, "APG");
                assertEquals(1L, page.totalElements());
                assertEquals(1L, page.items().getFirst().usageCount());
                assertEquals(3L, page.items().getFirst().stepCount());

                // 8. Audit rows recorded
                org.mockito.Mockito.verify(auditService, org.mockito.Mockito.atLeast(6))
                        .record(org.mockito.ArgumentMatchers.any());
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    private static void setAuthenticatedUser(UUID userId) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, "pm1", List.of("PM"), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }
}
