package com.velan.production.iam.api;

import com.velan.production.iam.internal.application.DepartmentService;
import com.velan.production.iam.internal.application.SectionService;
import com.velan.production.iam.internal.infrastructure.JdbcDepartmentRepository;
import com.velan.production.iam.internal.infrastructure.JdbcSectionRepository;
import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.cache.CacheConfig;
import com.velan.production.shared.cache.CacheInvalidator;
import com.velan.production.shared.cache.CacheNames;
import com.velan.production.shared.cache.CacheProperties;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.CacheManager;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DepartmentAndSectionIntegrationTests {

    private static final Instant NOW = Instant.parse("2026-11-30T06:30:00Z");

    @Test
    void departmentAndSectionCrudBlockingRulesCacheAndAuditWorkAgainstPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_dept_sec", (conn, schema) -> {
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
                CacheManager cacheManager = new CacheConfig().cacheManager(
                        new CacheProperties(Duration.ofMinutes(10), 1000, Map.of()),
                        providerOf(com.github.benmanes.caffeine.cache.Ticker.systemTicker()));
                CacheInvalidator cacheInvalidator = new CacheInvalidator(cacheManager);

            JdbcDepartmentRepository deptRepo = new JdbcDepartmentRepository(jdbcProvider);
            JdbcSectionRepository secRepo = new JdbcSectionRepository(jdbcProvider);
            DepartmentService deptService = new DepartmentService(deptRepo, auditService, cacheInvalidator, clockProvider);
            SectionService secService = new SectionService(secRepo, auditService, cacheInvalidator, clockProvider);

            // 1. SYSTEM department is seeded and protected
            UUID systemId = jdbc.queryForObject("SELECT id FROM departments WHERE code = 'SYSTEM'", UUID.class);
            assertNotNull(systemId);
            assertThrows(ConflictException.class, () -> deptService.update(systemId, "SYS2", "System"));
            assertThrows(ConflictException.class, () -> deptService.updateStatus(systemId, false, "no"));

            // 2. Department CRUD + pagination + filter + audit
            DepartmentResponse prod = tx.execute(s -> deptService.create("PROD", "Production Shop"));
            assertNotNull(prod);
            assertEquals("PROD", prod.code());
            assertThrows(ConflictException.class, () -> deptService.create("PROD", "Duplicate"));

            PageQuery.PageResult<DepartmentResponse> page = deptService.list(0, 20, "code,asc", true, "prod");
            assertEquals(1, page.totalElements());
            assertEquals(prod.id(), page.items().getFirst().id());

            // Populate cache entry, then update and verify eviction after commit
            assertTrue(deptRepo.findById(prod.id()).isPresent());
            cacheManager.getCache(CacheNames.DEPARTMENTS).put(prod.id(), prod);
            assertNotNull(cacheManager.getCache(CacheNames.DEPARTMENTS).get(prod.id()));
            DepartmentResponse updatedDept = tx.execute(s -> deptService.update(prod.id(), "PROD-1", "Production Floor"));
            assertEquals("PROD-1", updatedDept.code());
            assertNull(cacheManager.getCache(CacheNames.DEPARTMENTS).get(prod.id()));

            // 3. Department deactivation blocked by active user, allowed after user deactivated
            UUID userId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO users (id, name, login, password_hash, employee_id, department_id, active)
                    VALUES (?, 'Op One', 'op.one', '$2a$04$dummy', 'EMP-100', ?, TRUE)
                    """, userId, prod.id());
            ConflictException deptBlock = assertThrows(ConflictException.class,
                    () -> tx.execute(s -> deptService.updateStatus(prod.id(), false, "retire")));
            assertTrue(deptBlock.getMessage().contains("1 active user(s)"));

            jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", userId);
            DepartmentResponse deactivatedDept = tx.execute(s -> deptService.updateStatus(prod.id(), false, "retired"));
            assertFalse(deactivatedDept.active());

            // 4. Section CRUD + blocking rules (active user, active operation, active machine)
            SectionResponse cnc = tx.execute(s -> secService.create("CNC", "CNC Turning"));
            assertTrue(secRepo.findById(cnc.id()).isPresent());
            cacheManager.getCache(CacheNames.SECTIONS).put(cnc.id(), cnc);
            assertNotNull(cacheManager.getCache(CacheNames.SECTIONS).get(cnc.id()));

            tx.execute(s -> secService.update(cnc.id(), "CNC-1", "CNC Turning Bay"));
            assertNull(cacheManager.getCache(CacheNames.SECTIONS).get(cnc.id()));

            jdbc.update("UPDATE users SET active = TRUE WHERE id = ?", userId);
            jdbc.update("INSERT INTO user_sections (id, user_id, section_id) VALUES (?, ?, ?)",
                    UUID.randomUUID(), userId, cnc.id());
            UUID opId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO operations (id, code, name, section_id, kind, active)
                    VALUES (?, 'OP-TURN', 'Turning', ?, 'IN_HOUSE', TRUE)
                    """, opId, cnc.id());
            UUID machineId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO machines (id, code, name, section_id, active)
                    VALUES (?, 'M-01', 'Lathe 1', ?, TRUE)
                    """, machineId, cnc.id());

            ConflictException secBlock = assertThrows(ConflictException.class,
                    () -> tx.execute(s -> secService.updateStatus(cnc.id(), false, "retire")));
            assertTrue(secBlock.getMessage().contains("1 active user(s)"));
            assertTrue(secBlock.getMessage().contains("1 active operation(s)"));
            assertTrue(secBlock.getMessage().contains("1 active machine(s)"));

            jdbc.update("UPDATE users SET active = FALSE WHERE id = ?", userId);
            jdbc.update("UPDATE operations SET active = FALSE WHERE id = ?", opId);
            jdbc.update("UPDATE machines SET active = FALSE WHERE id = ?", machineId);

            SectionResponse deactivatedSec = tx.execute(s -> secService.updateStatus(cnc.id(), false, "retired"));
            assertFalse(deactivatedSec.active());

            // 5. Verify audit rows recorded for CREATE, UPDATE, STATUS_CHANGE
            Integer deptAuditCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'DEPARTMENT' AND entity_id = ?",
                    Integer.class, prod.id().toString());
            Integer secAuditCount = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'SECTION' AND entity_id = ?",
                    Integer.class, cnc.id().toString());
            assertEquals(3, deptAuditCount);
            assertEquals(3, secAuditCount);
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
