package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ChecklistParameterService;
import com.velan.production.engineering.internal.application.ChecklistService;
import com.velan.production.engineering.internal.application.OperationLinkService;
import com.velan.production.engineering.internal.application.OperationService;
import com.velan.production.engineering.internal.application.ParameterOptionService;
import com.velan.production.engineering.internal.application.ParameterService;
import com.velan.production.engineering.internal.application.UnitService;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MasterDataEndToEndTests {

    private static final Instant NOW = Instant.parse("2026-11-30T15:00:00Z");

    @Test
    void fullMasterDataEndToEndFlowAcrossAllSixParameterTypesChecklistsMachinesOperationsAndTemplates() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_md_e2e", (conn, schema) -> {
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
                UnitService unitService = new UnitService(unitRepo, auditService, clockProvider);
                UnitValidationService unitValidation = new UnitValidationService(unitRepo);

                JdbcParameterRepository paramRepo = new JdbcParameterRepository(jdbcProvider);
                JdbcParameterOptionRepository optRepo = new JdbcParameterOptionRepository(jdbcProvider);
                ParameterService paramService = new ParameterService(paramRepo, optRepo, unitValidation, auditService, clockProvider);
                ParameterOptionService optService = new ParameterOptionService(paramRepo, optRepo, auditService);

                JdbcChecklistRepository clRepo = new JdbcChecklistRepository(jdbcProvider);
                JdbcChecklistParameterRepository clParamRepo = new JdbcChecklistParameterRepository(jdbcProvider);
                ChecklistService clService = new ChecklistService(clRepo, clParamRepo, auditService, clockProvider);
                ChecklistParameterService clLinkService = new ChecklistParameterService(clRepo, clParamRepo, paramRepo, auditService);

                JdbcMachineRepository machineRepo = new JdbcMachineRepository(jdbcProvider);
                MachineService machineService = new MachineService(machineRepo, auditService, clockProvider);

                JdbcOperationRepository opRepo = new JdbcOperationRepository(jdbcProvider);
                JdbcOperationLinkRepository opLinkRepo = new JdbcOperationLinkRepository(jdbcProvider);
                OperationService opService = new OperationService(opRepo, opLinkRepo, clParamRepo, auditService, clockProvider);
                OperationLinkService opLinkService = new OperationLinkService(
                        opRepo, opLinkRepo, clRepo, clParamRepo, paramRepo, auditService);

                // 1. Units
                UnitResponse unit = tx.execute(s -> unitService.create("rpm", "Revolutions per Minute"));

                // 2. All 6 parameter types
                ParameterResponse pStaticNum = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_SPEED", "Spindle Speed", ParameterKind.STATIC, ParameterDataType.NUMERIC, unit.code(), new BigDecimal("1200.0000"), null, null)));
                ParameterResponse pDynNum = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_OD", "Outer Diameter", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", null, null, null)));
                ParameterResponse pYesNo = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_CLEAN", "Deburred", ParameterKind.STATIC, ParameterDataType.YES_NO, null, null, true, null)));
                ParameterResponse pSelect = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_FIN", "Finish", ParameterKind.STATIC, ParameterDataType.SINGLE_SELECT, null, null, null, null)));
                ParameterOptionResponse opt1 = tx.execute(s -> optService.create(pSelect.id(), "GOOD", "Good"));
                tx.execute(s -> optService.create(pSelect.id(), "FAIR", "Fair"));
                tx.execute(s -> paramService.update(pSelect.id(), new ParameterUpdateRequest(
                        "Finish", ParameterKind.STATIC, ParameterDataType.SINGLE_SELECT, null, null, null, opt1.id())));
                ParameterResponse pText = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_REM", "Remarks", ParameterKind.DYNAMIC, ParameterDataType.TEXT, null, null, null, null)));
                ParameterResponse pSig = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_SIG", "Operator Sign", ParameterKind.STATIC, ParameterDataType.SIGNATURE, null, null, null, null)));
                ParameterResponse pImg = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_IMG", "Photo", ParameterKind.DYNAMIC, ParameterDataType.IMAGE, null, null, null, null)));

                // 3. Checklist with ordered parameters
                ChecklistResponse cl = tx.execute(s -> clService.create(
                        new ChecklistCreateRequest("CL_E2E", "E2E Checklist", "All checks")));
                tx.execute(s -> clLinkService.addParameter(cl.id(), pStaticNum.id()));
                tx.execute(s -> clLinkService.addParameter(cl.id(), pDynNum.id()));
                tx.execute(s -> clLinkService.addParameter(cl.id(), pYesNo.id()));
                tx.execute(s -> clLinkService.addParameter(cl.id(), pSelect.id()));
                tx.execute(s -> clLinkService.addParameter(cl.id(), pSig.id()));
                tx.execute(s -> clLinkService.addParameter(cl.id(), pImg.id()));

                // 4. Section + machine
                UUID secId = UUID.randomUUID();
                jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'E2E_SEC', 'E2E Bay', TRUE)", secId);
                MachineResponse machine = tx.execute(s -> machineService.create(
                        new MachineCreateRequest("E2E-LATHE", "E2E Lathe", secId)));

                // 5. IN_HOUSE Operation linking checklist + direct param (pText) + machine
                OperationResponse op = tx.execute(s -> opService.create(new OperationCreateRequest(
                        "OP10_E2E", "E2E Turning", secId, OperationKind.IN_HOUSE)));
                tx.execute(s -> opLinkService.addChecklist(op.id(), cl.id()));
                tx.execute(s -> opLinkService.addParameter(op.id(), pText.id()));
                tx.execute(s -> opLinkService.addMachine(op.id(), machine.id()));

                OperationDetailResponse detail = opService.getById(op.id());
                assertEquals(7L, detail.effectiveParameterCount());
                assertEquals(0L, detail.usageCount());
                assertTrue(detail.usedByTemplates().isEmpty());
                assertEquals("P_SPEED", detail.effectiveParameters().get(0).code());
                assertEquals("P_REM", detail.effectiveParameters().get(6).code());
                assertEquals("DIRECT", detail.effectiveParameters().get(6).source());

                // 6. Insert process template step -> usageCount = 1, kind locked, templates listed
                UUID tplId = UUID.randomUUID();
                jdbc.update("INSERT INTO process_templates (id, code, name, active) VALUES (?, 'TPL_E2E', 'E2E Route', TRUE)", tplId);
                jdbc.update("INSERT INTO process_template_steps (id, template_id, position, node_type, operation_id) VALUES (?, ?, 1, 'OPERATION', ?)",
                        UUID.randomUUID(), tplId, op.id());

                OperationDetailResponse withTpl = opService.getById(op.id());
                assertEquals(1L, withTpl.usageCount());
                assertEquals(1, withTpl.usedByTemplates().size());
                assertThrows(ConflictException.class, () -> opService.update(
                        op.id(), new OperationUpdateRequest("E2E Turning", secId, OperationKind.QC)));

                // 7. Deactivate items in use -> existing links stay, new links rejected
                tx.execute(s -> clService.updateStatus(cl.id(), false, "Deactivate cl"));
                tx.execute(s -> machineService.updateStatus(machine.id(), false, "Deactivate machine"));
                tx.execute(s -> opService.updateStatus(op.id(), false, "Deactivate op"));

                OperationDetailResponse afterDeactivate = opService.getById(op.id());
                assertFalse(afterDeactivate.active());
                assertEquals(7L, afterDeactivate.effectiveParameterCount());
                assertEquals(1L, afterDeactivate.machineCount());

                OperationResponse op2 = tx.execute(s -> opService.create(new OperationCreateRequest(
                        "OP20_E2E", "E2E Op 2", secId, OperationKind.IN_HOUSE)));
                assertThrows(BusinessRuleException.class, () -> opLinkService.addChecklist(op2.id(), cl.id()));
                assertThrows(BusinessRuleException.class, () -> opLinkService.addMachine(op2.id(), machine.id()));

                // 8. Verify audit rows exist for mutations
                Integer totalAudits = jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs", Integer.class);
                assertTrue(totalAudits != null && totalAudits >= 20);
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
