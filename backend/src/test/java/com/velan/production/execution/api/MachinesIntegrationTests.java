package com.velan.production.execution.api;

import com.velan.production.execution.internal.application.MachineService;
import com.velan.production.execution.internal.infrastructure.JdbcMachineRepository;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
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

class MachinesIntegrationTests {

    private static final Instant NOW = Instant.parse("2026-11-30T13:15:00Z");

    @Test
    void machineCrudSectionValidationUsageCountDeactivateAndAuditWorkAgainstPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_machines_it", (conn, schema) -> {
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

                JdbcMachineRepository repo = new JdbcMachineRepository(jdbcProvider);
                MachineService service = new MachineService(repo, auditService, clockProvider);

                UUID secActive = UUID.randomUUID();
                UUID secInactive = UUID.randomUUID();
                jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'TURNING', 'Turning Bay', TRUE)", secActive);
                jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'OLD_SEC', 'Old Bay', FALSE)", secInactive);

                // 1. Missing or inactive section 422
                assertThrows(BusinessRuleException.class, () -> service.create(
                        new MachineCreateRequest("LATHE-01", "Lathe 1", UUID.randomUUID())));
                assertThrows(BusinessRuleException.class, () -> service.create(
                        new MachineCreateRequest("LATHE-01", "Lathe 1", secInactive)));

                // 2. Create & case-insensitive duplicate 409
                MachineResponse created = tx.execute(s -> service.create(
                        new MachineCreateRequest("LATHE-01", "CNC Lathe 1", secActive)));
                assertNotNull(created);
                assertEquals("Turning Bay", created.sectionName());
                assertEquals(0L, created.usageCount());
                assertThrows(ConflictException.class, () -> service.create(
                        new MachineCreateRequest("lathe-01", "Dup", secActive)));

                // 3. M2 regression: deactivate secActive -> rename machine succeeds, changing to secInactive fails 422
                jdbc.update("UPDATE sections SET active = FALSE WHERE id = ?", secActive);
                MachineResponse renamed = tx.execute(s -> service.update(
                        created.id(), new MachineUpdateRequest("CNC Lathe 1 Updated", secActive)));
                assertEquals("CNC Lathe 1 Updated", renamed.name());

                assertThrows(BusinessRuleException.class, () -> service.update(
                        created.id(), new MachineUpdateRequest("CNC Lathe 1 Updated", secInactive)));

                // 4. usageCount from operation_machines + deactivate in use allowed
                UUID opId = UUID.randomUUID();
                jdbc.update("INSERT INTO operations (id, code, name, section_id, kind) VALUES (?, 'OP10', 'Turn', ?, 'IN_HOUSE')",
                        opId, secActive);
                jdbc.update("INSERT INTO operation_machines (id, operation_id, machine_id) VALUES (?, ?, ?)",
                        UUID.randomUUID(), opId, created.id());

                // 4b. New 12.6 guard: changing sectionId while linked to operation is rejected (409)
                UUID secOther = UUID.randomUUID();
                jdbc.update("INSERT INTO sections (id, code, name, active) VALUES (?, 'MILLING', 'Milling Bay', TRUE)", secOther);
                assertThrows(ConflictException.class, () -> service.update(
                        created.id(), new MachineUpdateRequest("CNC Lathe 1 Updated", secOther)));

                MachineResponse deactivated = tx.execute(s -> service.updateStatus(created.id(), false, "Maintenance"));
                assertFalse(deactivated.active());
                assertEquals(1L, deactivated.usageCount());

                // 4c. Bug fix regression: cannot reactivate machine while its section is inactive (422)
                assertThrows(BusinessRuleException.class, () -> service.updateStatus(created.id(), true, "Try reactivate"));

                // 5. Paging & filters
                PageQuery.PageResult<MachineResponse> page = service.list(0, 20, "code,asc", false, secActive, "lathe");
                assertEquals(1, page.totalElements());
                assertEquals(1L, page.items().getFirst().usageCount());

                // 6. Audit rows written
                Integer audits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'MACHINE' AND entity_id = ?",
                        Integer.class, created.id().toString());
                assertEquals(3, audits); // CREATE, UPDATE, STATUS_CHANGE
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
