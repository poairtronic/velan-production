package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ChecklistParameterService;
import com.velan.production.engineering.internal.application.ChecklistService;
import com.velan.production.engineering.internal.application.ParameterService;
import com.velan.production.engineering.internal.application.UnitValidationService;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.engineering.internal.infrastructure.JdbcChecklistParameterRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcChecklistRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcParameterOptionRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcParameterRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcUnitRepository;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChecklistsIntegrationTests {

    private static final Instant NOW = Instant.parse("2026-11-30T12:30:00Z");

    @Test
    void checklistAndParameterLinksUsageCountReorderRemoveAndAuditWorkAgainstPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_checklists_it", (conn, schema) -> {
            DatabaseTestSupport.migrateSchema(cfg, schema);
            DataSource ds = DatabaseTestSupport.getSharedDataSource(cfg, schema);
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));

            ObjectProvider<JdbcTemplate> jdbcProvider = providerOf(jdbc);
            ObjectProvider<Clock> clockProvider = providerOf(Clock.fixed(NOW, ZoneOffset.UTC));

            try (AnnotationConfigApplicationContext auditCtx = new AnnotationConfigApplicationContext()) {
                auditCtx.registerBean(JdbcTemplate.class, () -> jdbc);
                auditCtx.registerBean(AuditProperties.class, () -> new AuditProperties(List.of("password", "token")));
                ObjectMapper objectMapper = new ObjectMapper();
                auditCtx.registerBean(ObjectMapper.class, () -> objectMapper);
                auditCtx.registerBean(Clock.class, () -> Clock.fixed(NOW, ZoneOffset.UTC));
                auditCtx.scan("com.velan.production.shared.audit");
                auditCtx.refresh();
                AuditService auditService = auditCtx.getBean(AuditService.class);

                JdbcUnitRepository unitRepo = new JdbcUnitRepository(jdbcProvider);
                UnitValidationService unitValidation = new UnitValidationService(unitRepo);
                JdbcParameterRepository paramRepo = new JdbcParameterRepository(jdbcProvider);
                JdbcParameterOptionRepository optRepo = new JdbcParameterOptionRepository(jdbcProvider);
                ParameterService paramService = new ParameterService(
                        paramRepo, optRepo, unitValidation, auditService, clockProvider);

                JdbcChecklistRepository checklistRepo = new JdbcChecklistRepository(jdbcProvider);
                JdbcChecklistParameterRepository linkRepo = new JdbcChecklistParameterRepository(jdbcProvider);
                ChecklistService checklistService = new ChecklistService(
                        checklistRepo, linkRepo, auditService, clockProvider);
                ChecklistParameterService linkService = new ChecklistParameterService(
                        checklistRepo, linkRepo, paramRepo, auditService);

                // 1. Create empty checklist & case-insensitive duplicate 409
                ChecklistResponse cl = tx.execute(s -> checklistService.create(
                        new ChecklistCreateRequest("CL_TURN", "Turning Inspection", "Standard turning checks")));
                assertNotNull(cl);
                assertEquals(0L, cl.parameterCount());
                assertEquals(0L, cl.usageCount());
                assertThrows(ConflictException.class, () -> checklistService.create(
                        new ChecklistCreateRequest("cl_turn", "Dup", null)));

                // 2. Mix DYNAMIC NUMERIC + STATIC TEXT + inactive parameter rejected 422
                ParameterResponse p1 = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_LEN", "Length", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", null, null, null)));
                ParameterResponse p2 = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_NOTE", "Visual Note", ParameterKind.STATIC, ParameterDataType.TEXT, null, null, null, null)));
                ParameterResponse p3 = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_DIA", "Diameter", ParameterKind.STATIC, ParameterDataType.NUMERIC, "mm", new BigDecimal("10.0"), null, null)));
                ParameterResponse pInactive = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_OLD", "Old", ParameterKind.STATIC, ParameterDataType.TEXT, null, null, null, null)));
                tx.execute(s -> paramService.updateStatus(pInactive.id(), false, "Retire"));

                assertThrows(BusinessRuleException.class, () -> linkService.addParameter(cl.id(), pInactive.id()));

                tx.execute(s -> linkService.addParameter(cl.id(), p1.id()));
                tx.execute(s -> linkService.addParameter(cl.id(), p2.id()));
                tx.execute(s -> linkService.addParameter(cl.id(), p3.id()));
                assertThrows(ConflictException.class, () -> linkService.addParameter(cl.id(), p1.id()));

                // 3. Reorder [p3, p1, p2]
                List<ChecklistParameterResponse> reordered = tx.execute(s ->
                        linkService.reorder(cl.id(), List.of(p3.id(), p1.id(), p2.id())));
                assertEquals(List.of(p3.id(), p1.id(), p2.id()),
                        reordered.stream().map(ChecklistParameterResponse::parameterId).toList());
                assertEquals(List.of(1, 2, 3),
                        reordered.stream().map(ChecklistParameterResponse::position).toList());

                // 4. Remove middle link (p1) & verify compaction to [1, 2]
                tx.executeWithoutResult(s -> linkService.removeParameter(cl.id(), p1.id()));
                ChecklistDetailResponse detail = checklistService.getById(cl.id());
                assertEquals(2L, detail.parameterCount());
                assertEquals(List.of(p3.id(), p2.id()),
                        detail.parameters().stream().map(ChecklistParameterResponse::parameterId).toList());
                assertEquals(List.of(1, 2),
                        detail.parameters().stream().map(ChecklistParameterResponse::position).toList());

                // 5. Parameter deactivated later stays inside existing checklist
                tx.execute(s -> paramService.updateStatus(p2.id(), false, "Deactivate later"));
                assertEquals(2L, checklistService.getById(cl.id()).parameterCount());

                // 6. usageCount from operation_checklists + deactivate in use allowed
                UUID secId = UUID.randomUUID();
                UUID opId = UUID.randomUUID();
                jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC1', 'Sec 1')", secId);
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP10', 'Turning', ?, 'IN_HOUSE')",
                        opId, secId);
                jdbc.update("INSERT INTO operation_checklists (id, operation_id, checklist_id, position) VALUES (?, ?, ?, 1)",
                        UUID.randomUUID(), opId, cl.id());

                // 6b. New 12.6 guard: adding a parameter already effective on an operation using this checklist is rejected (409)
                jdbc.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (?, ?, ?, 1)",
                        UUID.randomUUID(), opId, p1.id());
                assertThrows(ConflictException.class, () -> linkService.addParameter(cl.id(), p1.id()));

                ChecklistResponse deactivated = tx.execute(s -> checklistService.updateStatus(cl.id(), false, "Retire checklist"));
                assertFalse(deactivated.active());
                assertEquals(1L, deactivated.usageCount());
                assertEquals(2L, deactivated.parameterCount());

                // 7. Paging & search
                PageQuery.PageResult<ChecklistResponse> found = checklistService.list(0, 20, "code,asc", false, "turning");
                assertEquals(1, found.totalElements());
                assertEquals(cl.id(), found.items().getFirst().id());

                // 8. Audit rows written
                Integer clAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'CHECKLIST' AND entity_id = ?",
                        Integer.class, cl.id().toString());
                Integer linkAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'CHECKLIST_PARAMETER'",
                        Integer.class);
                assertEquals(3, clAudits); // CREATE, REORDER, STATUS_CHANGE
                assertEquals(4, linkAudits); // 3 adds + 1 remove
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        when(provider.getIfAvailable(any())).thenReturn(instance);
        return provider;
    }
}
