package com.velan.production.vendor.api;

import com.velan.production.shared.audit.AuditProperties;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import com.velan.production.shared.persistence.PageQuery;
import com.velan.production.vendor.internal.application.VendorService;
import com.velan.production.vendor.internal.infrastructure.JdbcVendorRepository;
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

class VendorsIntegrationTests {

    private static final Instant NOW = Instant.parse("2026-11-30T13:20:00Z");

    @Test
    void vendorCrudUsageCountDeactivatePagingAndAuditWorkAgainstPostgres() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_vendors_it", (conn, schema) -> {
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

                JdbcVendorRepository repo = new JdbcVendorRepository(jdbcProvider);
                VendorService service = new VendorService(repo, auditService, clockProvider);

                // 1. Create & case-insensitive duplicate 409
                VendorResponse created = tx.execute(s -> service.create(
                        new VendorCreateRequest("VND-HT1", "Apex Heat Treat")));
                assertNotNull(created);
                assertEquals(0L, created.usageCount());
                assertThrows(ConflictException.class, () -> service.create(
                        new VendorCreateRequest("vnd-ht1", "Dup")));

                // 2. Update name (code immutable)
                VendorResponse updated = tx.execute(s -> service.updateName(
                        created.id(), new VendorUpdateRequest("Apex Heat Treatment Pvt Ltd")));
                assertEquals("VND-HT1", updated.code());
                assertEquals("Apex Heat Treatment Pvt Ltd", updated.name());

                // 3. usageCount from vendor_dc_trackers + deactivate in use allowed
                UUID poId = UUID.randomUUID();
                UUID scId = UUID.randomUUID();
                UUID userId = UUID.randomUUID();
                UUID deptId = jdbc.queryForObject("SELECT id FROM departments WHERE code = 'SYSTEM'", UUID.class);
                jdbc.update("INSERT INTO users (id, name, login, password_hash, employee_id, department_id) VALUES (?, 'Admin', 'adm', 'h', 'E1', ?)",
                        userId, deptId);
                jdbc.update("INSERT INTO purchase_orders (id, po_number, source, created_by) VALUES (?, 'PO-1', 'MANUAL', ?)",
                        poId, userId);
                jdbc.update("INSERT INTO sc_headers (id, po_id, sc_number, source, status, created_by) VALUES (?, ?, 'SC-1', 'MANUAL', 'ACTIVE', ?)",
                        scId, poId, userId);
                jdbc.update("INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, status) VALUES (?, ?, ?, 'DC-100', 5, 'NOT_RECEIVED')",
                        UUID.randomUUID(), scId, created.id());

                VendorResponse deactivated = tx.execute(s -> service.updateStatus(created.id(), false, "Inactive vendor"));
                assertFalse(deactivated.active());
                assertEquals(1L, deactivated.usageCount());

                // 4. Paging & search
                PageQuery.PageResult<VendorResponse> page = service.list(0, 20, "code,asc", false, "apex");
                assertEquals(1, page.totalElements());
                assertEquals(1L, page.items().getFirst().usageCount());

                // 5. Audit rows
                Integer audits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE entity_type = 'VENDOR' AND entity_id = ?",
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
