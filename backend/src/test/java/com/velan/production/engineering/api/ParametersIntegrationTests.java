package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.ParameterOptionService;
import com.velan.production.engineering.internal.application.ParameterService;
import com.velan.production.engineering.internal.application.UnitService;
import com.velan.production.engineering.internal.application.UnitValidationService;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ParametersIntegrationTests {

    private static final Instant NOW = Instant.parse("2026-11-30T11:30:00Z");

    @Test
    void parameterAndOptionLifecycleValidationUsageCountAndAuditWorkAgainstPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_params_it", (conn, schema) -> {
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

                ParameterService paramService = new ParameterService(
                        paramRepo, optRepo, unitValidation, auditService, clockProvider);
                ParameterOptionService optionService = new ParameterOptionService(
                        paramRepo, optRepo, auditService);

                // 1. Create DYNAMIC NUMERIC with active unit, case-insensitive duplicate 409, invalid unit 422
                ParameterResponse od = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "OD_01", "Outer Diameter", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", null, null, null)));
                assertNotNull(od);
                assertEquals("mm", od.unit());
                assertThrows(ConflictException.class, () -> paramService.create(new ParameterCreateRequest(
                        "od_01", "Dup", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", null, null, null)));
                assertThrows(BusinessRuleException.class, () -> paramService.create(new ParameterCreateRequest(
                        "OD_BAD", "Bad Unit", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "unknown_unit", null, null, null)));

                // 2. STATIC SINGLE_SELECT + options + reorder + expectedOptionId + 409 deactivate guard
                ParameterResponse finish = tx.execute(s -> paramService.create(new ParameterCreateRequest(
                        "SURF_FIN", "Surface Finish", ParameterKind.STATIC, ParameterDataType.SINGLE_SELECT, null, null, null, null)));
                ParameterOptionResponse optA = tx.execute(s -> optionService.create(finish.id(), "RA1", "Ra 1.6"));
                ParameterOptionResponse optB = tx.execute(s -> optionService.create(finish.id(), "RA2", "Ra 3.2"));
                assertEquals(1, optA.position());
                assertEquals(2, optB.position());

                List<ParameterOptionResponse> reordered = tx.execute(s -> optionService.reorder(finish.id(), List.of(optB.id(), optA.id())));
                assertEquals(optB.id(), reordered.get(0).id());
                assertEquals(1, reordered.get(0).position());
                assertEquals(optA.id(), reordered.get(1).id());
                assertEquals(2, reordered.get(1).position());

                ParameterResponse withExpected = tx.execute(s -> paramService.update(finish.id(),
                        new ParameterUpdateRequest("Surface Finish", ParameterKind.STATIC, ParameterDataType.SINGLE_SELECT,
                                null, null, null, optB.id())));
                assertEquals(optB.id(), withExpected.expectedOptionId());

                // Cannot deactivate current expectedOptionId (409)
                assertThrows(ConflictException.class, () -> optionService.updateStatus(finish.id(), optB.id(), false, "no"));

                // Clearing expectedOptionId allows deactivating optB
                tx.execute(s -> paramService.update(finish.id(),
                        new ParameterUpdateRequest("Surface Finish", ParameterKind.STATIC, ParameterDataType.SINGLE_SELECT,
                                null, null, null, null)));
                ParameterOptionResponse optBInactive = tx.execute(s -> optionService.updateStatus(finish.id(), optB.id(), false, "retire"));
                assertFalse(optBInactive.active());

                // 3. Unused parameter can change kind/dataType and deactivates old options
                ParameterResponse converted = tx.execute(s -> paramService.update(finish.id(),
                        new ParameterUpdateRequest("Surface Note", ParameterKind.STATIC, ParameterDataType.NUMERIC,
                                "µm", new BigDecimal("1.6000"), null, null)));
                assertEquals(ParameterDataType.NUMERIC, converted.dataType());
                assertEquals("µm", converted.unit());
                assertNull(converted.expectedOptionId());
                assertFalse(optionService.list(finish.id()).get(0).active());

                // 4. usageCount from checklist_parameters + operation_parameters; lock kind/dataType when in use; allow deactivate
                UUID clId = UUID.randomUUID();
                UUID secId = UUID.randomUUID();
                UUID opId = UUID.randomUUID();
                jdbc.update("INSERT INTO checklists (id, code, name) VALUES (?, 'CL1', 'CL 1')", clId);
                jdbc.update("INSERT INTO checklist_parameters (id, checklist_id, parameter_id, position) VALUES (?, ?, ?, 1)",
                        UUID.randomUUID(), clId, od.id());
                jdbc.update("INSERT INTO sections (id, code, name) VALUES (?, 'SEC1', 'Sec 1')", secId);
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP10', 'Turning', ?, 'IN_HOUSE')",
                        opId, secId);
                jdbc.update("INSERT INTO operation_parameters (id, operation_id, parameter_id, position) VALUES (?, ?, ?, 1)",
                        UUID.randomUUID(), opId, od.id());

                ParameterResponse odInUse = paramService.getById(od.id());
                assertEquals(2L, odInUse.usageCount());
                assertThrows(ConflictException.class, () -> paramService.update(od.id(),
                        new ParameterUpdateRequest("Outer Diameter", ParameterKind.STATIC, ParameterDataType.TEXT,
                                null, null, null, null)));

                ParameterResponse deactivated = tx.execute(s -> paramService.updateStatus(od.id(), false, "Retire"));
                assertFalse(deactivated.active());
                assertEquals(2L, deactivated.usageCount());

                // 5. Paging and filters
                PageQuery.PageResult<ParameterResponse> filtered = paramService.list(
                        0, 20, "code,asc", true, ParameterKind.STATIC, ParameterDataType.NUMERIC, "surf");
                assertEquals(1, filtered.totalElements());
                assertEquals(finish.id(), filtered.items().getFirst().id());

                // 6. C9 regression: deactivating unit 'mm' allows unrelated name update on 'od',
                //    but changing unit to another inactive unit ('bar') fails 422
                UUID mmId = jdbc.queryForObject("SELECT id FROM units WHERE code = 'mm'", UUID.class);
                UUID barId = jdbc.queryForObject("SELECT id FROM units WHERE code = 'bar'", UUID.class);
                tx.execute(s -> unitService.updateStatus(mmId, false, "Deactivate mm"));
                tx.execute(s -> unitService.updateStatus(barId, false, "Deactivate bar"));

                ParameterResponse renamedWithInactiveUnit = tx.execute(s -> paramService.update(od.id(),
                        new ParameterUpdateRequest("Outer Diameter Renamed", ParameterKind.DYNAMIC,
                                ParameterDataType.NUMERIC, "mm", null, null, null)));
                assertEquals("Outer Diameter Renamed", renamedWithInactiveUnit.name());
                assertEquals("mm", renamedWithInactiveUnit.unit());

                assertThrows(BusinessRuleException.class, () -> paramService.update(od.id(),
                        new ParameterUpdateRequest("Outer Diameter Renamed", ParameterKind.DYNAMIC,
                                ParameterDataType.NUMERIC, "bar", null, null, null)));

                // 7. Audit rows written
                Integer paramAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'PARAMETER' AND entity_id = ?",
                        Integer.class, finish.id().toString());
                assertEquals(5, paramAudits); // CREATE, REORDER, UPDATE(set expected), UPDATE(clear expected), UPDATE(convert)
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
