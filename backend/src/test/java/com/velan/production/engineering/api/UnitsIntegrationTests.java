package com.velan.production.engineering.api;

import com.velan.production.engineering.internal.application.UnitService;
import com.velan.production.engineering.internal.application.UnitValidationService;
import com.velan.production.engineering.internal.infrastructure.JdbcUnitRepository;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UnitsIntegrationTests {

    private static final Instant NOW = Instant.parse("2026-11-30T10:30:00Z");

    @Test
    void unitCrudUsageCountDeactivateReactivatePagingAndAuditWorkAgainstPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_units_it", (conn, schema) -> {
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

                JdbcUnitRepository repo = new JdbcUnitRepository(jdbcProvider);
                UnitService unitService = new UnitService(repo, auditService, clockProvider);
                UnitValidationService validationService = new UnitValidationService(repo);

                // 1. Create & case-insensitive duplicate 409 (psi vs PSI, mm vs MM)
                UnitResponse created = tx.execute(s -> unitService.create("psi", "Pounds per square inch"));
                assertNotNull(created);
                assertEquals("psi", created.code());
                assertEquals(0L, created.usageCount());
                assertThrows(ConflictException.class, () -> unitService.create("psi", "Dup"));
                assertThrows(ConflictException.class, () -> unitService.create("PSI", "DupCase"));
                assertThrows(ConflictException.class, () -> unitService.create("MM", "MillimeterCase"));

                // 2. Update name (code stays immutable)
                UnitResponse updated = tx.execute(s -> unitService.updateName(created.id(), "PSI"));
                assertEquals("psi", updated.code());
                assertEquals("PSI", updated.name());

                // 3. Usage count reflects parameters referencing unit code; deactivation allowed when in use
                UUID mmId = jdbc.queryForObject("SELECT id FROM units WHERE code = 'mm'", UUID.class);
                assertNotNull(mmId);
                jdbc.update(
                        "INSERT INTO parameters (id, code, name, kind, data_type, unit) VALUES (?, 'P_OD', 'Outer Dia', 'DYNAMIC', 'NUMERIC', 'mm')",
                        UUID.randomUUID());

                UnitResponse mmFetched = unitService.getById(mmId);
                assertEquals(1L, mmFetched.usageCount());
                assertEquals("mm", validationService.validateOptionalActiveUnitCode("mm"));

                UnitResponse mmDeactivated = tx.execute(s -> unitService.updateStatus(mmId, false, "Testing in-use deactivation"));
                assertFalse(mmDeactivated.active());
                assertEquals(1L, mmDeactivated.usageCount());
                assertThrows(BusinessRuleException.class, () -> validationService.validateOptionalActiveUnitCode("mm"));

                UnitResponse mmReactivated = tx.execute(s -> unitService.updateStatus(mmId, true, "Reactivate"));
                assertTrue(mmReactivated.active());
                assertEquals("mm", validationService.validateOptionalActiveUnitCode("mm"));

                // 4. Paging, search, active filter
                PageQuery.PageResult<UnitResponse> activeSearch = unitService.list(0, 20, "code,asc", true, "psi");
                assertEquals(1, activeSearch.totalElements());
                assertEquals(created.id(), activeSearch.items().getFirst().id());

                // 5. Audit rows written
                Integer createAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'UNIT' AND entity_id = ? AND action = 'CREATE'",
                        Integer.class, created.id().toString());
                Integer updateAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'UNIT' AND entity_id = ? AND action = 'UPDATE'",
                        Integer.class, created.id().toString());
                Integer statusAudits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'UNIT' AND entity_id = ? AND action = 'STATUS_CHANGE'",
                        Integer.class, mmId.toString());
                assertEquals(1, createAudits);
                assertEquals(1, updateAudits);
                assertEquals(2, statusAudits);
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
