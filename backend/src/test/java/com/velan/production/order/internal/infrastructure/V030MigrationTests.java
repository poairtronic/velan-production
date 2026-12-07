package com.velan.production.order.internal.infrastructure;

import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V030MigrationTests {

    @Test
    void v030EnforcesCheckConstraintsCompositeFkAndIndexes() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withMigratedSchema(cfg, "velan_v030_test", (conn, schema) -> {
            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            UUID prodId = UUID.randomUUID();
            UUID sc1Id = UUID.randomUUID();
            UUID sc2Id = UUID.randomUUID();
            UUID sp1Id = UUID.randomUUID();
            jdbc.update("INSERT INTO products (id, name, active) VALUES (?, 'V030-Prod', TRUE)", prodId);
            jdbc.update("INSERT INTO sc_headers (id, sc_number, source, status, created_by) VALUES (?, 'SC-V30-1', 'MANUAL', 'ACTIVE', ?), (?, 'SC-V30-2', 'MANUAL', 'ACTIVE', ?)",
                    sc1Id, AuditService.SYSTEM_ACTOR_ID, sc2Id, AuditService.SYSTEM_ACTOR_ID);
            jdbc.update("INSERT INTO sc_products (id, sc_id, product_id, quantity) VALUES (?, ?, ?, 5)", sp1Id, sc1Id, prodId);

            // 1. ISSUED requires issued_at
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at) VALUES (?, ?, ?, 'ISSUED', 'RM', NULL)",
                    UUID.randomUUID(), sp1Id, sc1Id));

            // 2. MANUAL requires override_by and trimmed reason > 10 chars
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), NULL, '12345678901')",
                    UUID.randomUUID(), sp1Id, sc1Id));
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, '   1234567890   ')",
                    UUID.randomUUID(), sp1Id, sc1Id, AuditService.SYSTEM_ACTOR_ID));

            // 3. Composite FK to sc_products(id, sc_id)
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source) VALUES (?, ?, ?, 'NOT_ISSUED', 'RM')",
                    UUID.randomUUID(), sp1Id, sc2Id));

            // 4. Revoke fields all-or-none + reason > 10 chars
            UUID matId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO sc_product_material (id, sc_product_id, sc_id, status, source, issued_at, override_by, override_reason) VALUES (?, ?, ?, 'ISSUED', 'MANUAL', NOW(), ?, '12345678901')",
                    matId, sp1Id, sc1Id, AuditService.SYSTEM_ACTOR_ID);

            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "UPDATE sc_product_material SET status = 'NOT_ISSUED', issued_at = NULL, revoked_by = ?, revoked_reason = NULL, revoked_at = NOW() WHERE id = ?",
                    AuditService.SYSTEM_ACTOR_ID, matId));
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "UPDATE sc_product_material SET status = 'NOT_ISSUED', issued_at = NULL, revoked_by = ?, revoked_reason = '1234567890', revoked_at = NOW() WHERE id = ?",
                    AuditService.SYSTEM_ACTOR_ID, matId));

            int updated = jdbc.update(
                    "UPDATE sc_product_material SET status = 'NOT_ISSUED', issued_at = NULL, revoked_by = ?, revoked_reason = '12345678901', revoked_at = NOW() WHERE id = ?",
                    AuditService.SYSTEM_ACTOR_ID, matId);
            assertEquals(1, updated);

            // 5. Indexes exist
            List<String> indexes = jdbc.queryForList(
                    "SELECT indexname FROM pg_indexes WHERE schemaname = ? AND tablename = 'sc_product_material'",
                    String.class, schema);
            assertTrue(indexes.contains("idx_sc_pm_status_sc_id"));
            assertTrue(indexes.contains("idx_sc_pm_sc_id"));
            assertTrue(indexes.contains("idx_sc_pm_override_by"));
            assertTrue(indexes.contains("idx_sc_pm_revoked_by"));
        });
    }
}
