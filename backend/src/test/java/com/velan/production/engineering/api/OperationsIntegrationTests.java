package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ChecklistParameterService;
import com.velan.production.engineering.internal.application.ChecklistService;
import com.velan.production.engineering.internal.application.OperationLinkService;
import com.velan.production.engineering.internal.application.OperationService;
import com.velan.production.engineering.internal.application.ParameterService;
import com.velan.production.engineering.internal.application.UnitValidationService;
import com.velan.production.engineering.internal.domain.OperationKind;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.engineering.internal.infrastructure.JdbcChecklistParameterRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcChecklistRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcOperationLinkRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcOperationRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcParameterOptionRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcParameterRepository;
import com.velan.production.engineering.internal.infrastructure.JdbcUnitRepository;
import com.velan.production.execution.api.MachineCreateRequest;
import com.velan.production.execution.api.MachineResponse;
import com.velan.production.execution.internal.application.MachineService;
import com.velan.production.execution.internal.infrastructure.JdbcMachineRepository;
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

class OperationsIntegrationTests {

    private static final Instant NOW = Instant.parse("2026-11-30T14:30:00Z");

    @Test
    void operationAndLinksTemplateUsageGuardsAndAuditWorkAgainstPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_ops_it", (conn, schema) -> {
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

                JdbcChecklistRepository clRepo = new JdbcChecklistRepository(jdbcProvider);
                JdbcChecklistParameterRepository clParamRepo = new JdbcChecklistParameterRepository(jdbcProvider);
                ChecklistService clService = new ChecklistService(clRepo, clParamRepo, auditService, clockProvider);
                ChecklistParameterService clLinkService = new ChecklistParameterService(
                        clRepo, clParamRepo, paramRepo, auditService);

                JdbcMachineRepository machineRepo = new JdbcMachineRepository(jdbcProvider);
                MachineService machineService = new MachineService(machineRepo, auditService, clockProvider);

                JdbcOperationRepository opRepo = new JdbcOperationRepository(jdbcProvider);
                JdbcOperationLinkRepository opLinkRepo = new JdbcOperationLinkRepository(jdbcProvider);
                OperationService opService = new OperationService(
                        opRepo, opLinkRepo, clParamRepo, auditService, clockProvider);
                OperationLinkService opLinkService = new OperationLinkService(
                        opRepo, opLinkRepo, clRepo, clParamRepo, paramRepo, auditService);

                UUID secTurn = UUID.randomUUID();
                UUID secOther = UUID.randomUUID();
                UUID secInactive = UUID.randomUUID();
                jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'TURNING', 'Turning Bay', TRUE)", secTurn);
                jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'MILLING', 'Milling Bay', TRUE)", secOther);
                jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'OLD', 'Old Bay', FALSE)", secInactive);

                // 1. Create operations, duplicate 409 case-insensitive, inactive section 422
                assertThrows(BusinessRuleException.class, () -> opService.create(
                        new OperationCreateRequest("OP10_TURNING", "Turning", secInactive, OperationKind.IN_HOUSE)));
                OperationResponse opTurn = tx.execute(s -> opService.create(
                        new OperationCreateRequest("OP10_TURNING", "CNC Turning", secTurn, OperationKind.IN_HOUSE)));
                OperationResponse opQc = tx.execute(s -> opService.create(
                        new OperationCreateRequest("OP60_QC", "Final QC", secTurn, OperationKind.QC)));
                OperationResponse opHt = tx.execute(s -> opService.create(
                        new OperationCreateRequest("OP80_HT", "Heat Treatment", secTurn, OperationKind.VENDOR)));
                assertNotNull(opTurn);
                assertThrows(ConflictException.class, () -> opService.create(
                        new OperationCreateRequest("op10_turning", "Dup", secTurn, OperationKind.IN_HOUSE)));

                // 2. Parameters & checklists setup
                ParameterResponse p1 = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_OD", "Outer Dia", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", null, null, null)));
                ParameterResponse p2 = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_LEN", "Length", ParameterKind.STATIC, ParameterDataType.NUMERIC, "mm", new BigDecimal("50.0"), null, null)));
                ParameterResponse p3 = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_MARK", "Marking OK", ParameterKind.STATIC, ParameterDataType.YES_NO, null, null, true, null)));
                ParameterResponse pInactive = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_DEAD", "Dead", ParameterKind.STATIC, ParameterDataType.TEXT, null, null, null, null)));
                tx.execute(s -> paramService.updateStatus(pInactive.id(), false, "Retire"));

                ChecklistResponse clEmpty = tx.execute(s -> clService.create(
                        new ChecklistCreateRequest("CL_EMPTY", "Empty CL", null)));
                ChecklistResponse cl1 = tx.execute(s -> clService.create(
                        new ChecklistCreateRequest("CL_DIM", "Dimensions", null)));
                tx.execute(s -> clLinkService.addParameter(cl1.id(), p1.id()));
                tx.execute(s -> clLinkService.addParameter(cl1.id(), p2.id()));

                // 3. Empty checklist rejected 422; inactive parameter rejected 422
                assertThrows(BusinessRuleException.class, () -> opLinkService.addChecklist(opTurn.id(), clEmpty.id()));
                assertThrows(BusinessRuleException.class, () -> opLinkService.addParameter(opTurn.id(), pInactive.id()));

                // 4. Link checklist + direct parameter -> effectiveParameters = [p1, p2, p3]
                tx.execute(s -> opLinkService.addChecklist(opTurn.id(), cl1.id()));
                tx.execute(s -> opLinkService.addParameter(opTurn.id(), p3.id()));
                // Duplicate effective parameter rejected 409
                assertThrows(ConflictException.class, () -> opLinkService.addParameter(opTurn.id(), p1.id()));

                OperationDetailResponse detail = opService.getById(opTurn.id());
                assertEquals(1L, detail.checklistCount());
                assertEquals(1L, detail.directParameterCount());
                assertEquals(3L, detail.effectiveParameterCount());
                assertEquals(List.of("P_OD", "P_LEN", "P_MARK"),
                        detail.effectiveParameters().stream().map(OperationEffectiveParameterResponse::code).toList());
                assertEquals(List.of("CHECKLIST", "CHECKLIST", "DIRECT"),
                        detail.effectiveParameters().stream().map(OperationEffectiveParameterResponse::source).toList());

                // 5. Machines: IN_HOUSE and QC allowed; VENDOR rejected 422; other-section rejected 422
                MachineResponse mTurn = tx.execute(s -> machineService.create(
                        new MachineCreateRequest("LATHE-01", "Lathe 1", secTurn)));
                MachineResponse mOther = tx.execute(s -> machineService.create(
                        new MachineCreateRequest("VMC-01", "VMC 1", secOther)));

                tx.execute(s -> opLinkService.addMachine(opTurn.id(), mTurn.id()));
                tx.execute(s -> opLinkService.addMachine(opQc.id(), mTurn.id()));
                assertThrows(BusinessRuleException.class, () -> opLinkService.addMachine(opHt.id(), mTurn.id()));
                assertThrows(BusinessRuleException.class, () -> opLinkService.addMachine(opTurn.id(), mOther.id()));

                // Section-change guard 409 while machine linked; kind to VENDOR guard 409 while machine linked
                assertThrows(ConflictException.class, () -> opService.update(
                        opTurn.id(), new OperationUpdateRequest("CNC Turning", secOther, OperationKind.IN_HOUSE)));
                assertThrows(ConflictException.class, () -> opService.update(
                        opTurn.id(), new OperationUpdateRequest("CNC Turning", secTurn, OperationKind.VENDOR)));

                // 6. Template usage: insert process_templates + process_template_steps -> usageCount = 1, kind locked 409, deactivate allowed
                UUID tplId = UUID.randomUUID();
                jdbc.update("INSERT INTO process_templates (id, code, name, active) VALUES (?, 'TPL_VALVE', 'Valve Route', TRUE)", tplId);
                jdbc.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (?, ?, 1, 'OPERATION', ?)",
                        UUID.randomUUID(), tplId, opTurn.id());

                OperationDetailResponse withTpl = opService.getById(opTurn.id());
                assertEquals(1L, withTpl.usageCount());
                assertEquals(1, withTpl.usedByTemplates().size());
                assertEquals("TPL_VALVE", withTpl.usedByTemplates().getFirst().code());

                assertThrows(ConflictException.class, () -> opService.update(
                        opTurn.id(), new OperationUpdateRequest("CNC Turning", secTurn, OperationKind.QC)));

                OperationResponse deactivated = tx.execute(s -> opService.updateStatus(opTurn.id(), false, "Retire op"));
                assertFalse(deactivated.active());
                assertEquals(1L, deactivated.usageCount());

                // 6b. Bug fix regression: cannot reactivate operation while its section is inactive (422)
                jdbc.update("UPDATE sections SET active = FALSE WHERE id = ?", secTurn);
                assertThrows(BusinessRuleException.class, () -> opService.updateStatus(opTurn.id(), true, "Try reactivate"));
                jdbc.update("UPDATE sections SET active = TRUE WHERE id = ?", secTurn);

                // 7. Paging & filters + audit rows
                PageQuery.PageResult<OperationResponse> page = opService.list(
                        0, 20, "code,asc", false, secTurn, OperationKind.IN_HOUSE, "turning");
                assertEquals(1, page.totalElements());

                Integer opAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'OPERATION' AND entity_id = ?",
                        Integer.class, opTurn.id().toString());
                assertEquals(2, opAudits); // CREATE, STATUS_CHANGE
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
