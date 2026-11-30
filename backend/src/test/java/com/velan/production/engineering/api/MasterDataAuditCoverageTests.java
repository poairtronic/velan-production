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
import com.velan.production.execution.api.MachineUpdateRequest;
import com.velan.production.execution.internal.application.MachineService;
import com.velan.production.execution.internal.infrastructure.JdbcMachineRepository;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.vendor.api.VendorCreateRequest;
import com.velan.production.vendor.api.VendorResponse;
import com.velan.production.vendor.api.VendorUpdateRequest;
import com.velan.production.vendor.internal.application.VendorService;
import com.velan.production.vendor.internal.infrastructure.JdbcVendorRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MasterDataAuditCoverageTests {

    private static final Instant NOW = Instant.parse("2026-11-30T15:15:00Z");

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void everyWriteOperationWritesAuditRowWithEntityTypeEntityIdAndActor() throws Exception {
        UUID actorId = UUID.randomUUID();
        AuthenticatedUser principal = new AuthenticatedUser(actorId, "ADM-1", List.of("ADMIN"), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));

        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_md_audit", (conn, schema) -> {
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

                UUID deptId = jdbc.queryForObject("SELECT id FROM departments WHERE code = 'SYSTEM'", UUID.class);
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Admin', 'adm_audit', 'h', 'ADM-1', ?)",
                        actorId, deptId);
                UUID secId = UUID.randomUUID();
                jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'AUD_SEC', 'Audit Sec', TRUE)", secId);

                JdbcUnitRepository unitRepo = new JdbcUnitRepository(jdbcProvider);
                UnitService unitService = new UnitService(unitRepo, auditService, clockProvider);
                JdbcParameterRepository paramRepo = new JdbcParameterRepository(jdbcProvider);
                JdbcParameterOptionRepository optRepo = new JdbcParameterOptionRepository(jdbcProvider);
                ParameterService paramService = new ParameterService(paramRepo, optRepo, new UnitValidationService(unitRepo), auditService, clockProvider);
                ParameterOptionService optService = new ParameterOptionService(paramRepo, optRepo, auditService);
                JdbcChecklistRepository clRepo = new JdbcChecklistRepository(jdbcProvider);
                JdbcChecklistParameterRepository clParamRepo = new JdbcChecklistParameterRepository(jdbcProvider);
                ChecklistService clService = new ChecklistService(clRepo, clParamRepo, auditService, clockProvider);
                ChecklistParameterService clLinkService = new ChecklistParameterService(clRepo, clParamRepo, paramRepo, auditService);
                MachineService machineService = new MachineService(new JdbcMachineRepository(jdbcProvider), auditService, clockProvider);
                VendorService vendorService = new VendorService(new JdbcVendorRepository(jdbcProvider), auditService, clockProvider);
                JdbcOperationRepository opRepo = new JdbcOperationRepository(jdbcProvider);
                JdbcOperationLinkRepository opLinkRepo = new JdbcOperationLinkRepository(jdbcProvider);
                OperationService opService = new OperationService(opRepo, opLinkRepo, clParamRepo, auditService, clockProvider);
                OperationLinkService opLinkService = new OperationLinkService(opRepo, opLinkRepo, clRepo, clParamRepo, paramRepo, auditService);

                // Execute all write types
                UnitResponse u = tx.execute(s -> unitService.create("aud", "Audit Unit"));
                tx.execute(s -> unitService.updateName(u.id(), "Audit Unit 2"));
                tx.execute(s -> unitService.updateStatus(u.id(), false, "retire"));

                ParameterResponse p1 = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_AUD1", "Param 1", ParameterKind.DYNAMIC, ParameterDataType.SINGLE_SELECT, null, null, null, null)));
                ParameterResponse p2 = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "P_AUD2", "Param 2", ParameterKind.DYNAMIC, ParameterDataType.TEXT, null, null, null, null)));
                ParameterOptionResponse opt1 = tx.execute(s -> optService.create(p1.id(), "O1", "Opt 1"));
                ParameterOptionResponse opt2 = tx.execute(s -> optService.create(p1.id(), "O2", "Opt 2"));
                tx.execute(s -> optService.updateLabel(p1.id(), opt1.id(), "Opt 1b"));
                tx.execute(s -> optService.updateStatus(p1.id(), opt2.id(), false, "off"));
                tx.execute(s -> optService.reorder(p1.id(), List.of(opt2.id(), opt1.id())));

                ChecklistResponse cl = tx.execute(s -> clService.create(new ChecklistCreateRequest("CL_AUD", "CL Audit", null)));
                tx.execute(s -> clService.update(cl.id(), new ChecklistUpdateRequest("CL Audit 2", "desc")));
                tx.execute(s -> clLinkService.addParameter(cl.id(), p1.id()));
                tx.executeWithoutResult(s -> clLinkService.removeParameter(cl.id(), p1.id()));
                tx.execute(s -> clLinkService.addParameter(cl.id(), p1.id()));
                tx.execute(s -> clService.updateStatus(cl.id(), false, "off"));
                tx.execute(s -> clService.updateStatus(cl.id(), true, "on"));

                MachineResponse m = tx.execute(s -> machineService.create(new MachineCreateRequest("M_AUD", "M Audit", secId)));
                tx.execute(s -> machineService.update(m.id(), new MachineUpdateRequest("M Audit 2", secId)));
                tx.execute(s -> machineService.updateStatus(m.id(), false, "off"));
                tx.execute(s -> machineService.updateStatus(m.id(), true, "on"));

                VendorResponse v = tx.execute(s -> vendorService.create(new VendorCreateRequest("V_AUD", "V Audit")));
                tx.execute(s -> vendorService.updateName(v.id(), new VendorUpdateRequest("V Audit 2")));
                tx.execute(s -> vendorService.updateStatus(v.id(), false, "off"));

                OperationResponse op = tx.execute(s -> opService.create(new OperationCreateRequest("OP_AUD", "OP Audit", secId, OperationKind.IN_HOUSE)));
                tx.execute(s -> opService.update(op.id(), new OperationUpdateRequest("OP Audit 2", secId, OperationKind.QC)));
                tx.execute(s -> opLinkService.addChecklist(op.id(), cl.id()));
                tx.execute(s -> opLinkService.addParameter(op.id(), p2.id()));
                tx.execute(s -> opLinkService.addMachine(op.id(), m.id()));
                tx.executeWithoutResult(s -> opLinkService.removeMachine(op.id(), m.id()));
                tx.executeWithoutResult(s -> opLinkService.removeParameter(op.id(), p2.id()));
                tx.executeWithoutResult(s -> opLinkService.removeChecklist(op.id(), cl.id()));
                tx.execute(s -> opService.updateStatus(op.id(), false, "off"));

                List<Map<String, Object>> rows = jdbc.queryForList(
                        "SELECT entity_type, entity_id, action, actor_id, actor_role FROM audit_logs");
                assertTrue(rows.size() >= 30);
                for (Map<String, Object> row : rows) {
                    assertEquals(actorId, row.get("actor_id"));
                    assertEquals("ADMIN", row.get("actor_role"));
                }
                Set<String> entityTypes = rows.stream().map(r -> (String) r.get("entity_type")).collect(java.util.stream.Collectors.toSet());
                assertEquals(Set.of(
                        "UNIT", "PARAMETER", "PARAMETER_OPTION", "CHECKLIST", "CHECKLIST_PARAMETER",
                        "MACHINE", "VENDOR", "OPERATION", "OPERATION_CHECKLIST", "OPERATION_PARAMETER", "OPERATION_MACHINE"),
                        entityTypes);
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
