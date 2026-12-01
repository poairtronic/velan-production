package com.velan.production.integration.internal.infrastructure;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V021MigrationTests {

    @Test
    void v021AppliesCleanlyEnforcesConstraintsAndSeedsAdminOnlyPermission() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v021_test", (conn, schema) -> {
            Flyway flyway = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .target("21")
                    .load();

            var result = flyway.migrate();
            assertEquals(21, result.migrationsExecuted, "Expected V001 through V021 executed");
            flyway.validate();

            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            // 1. Permission INTEGRATION_SYNC_MANAGE seeded for ADMIN only; INTEGRATION_STATUS_VIEW unchanged (ADMIN + PM)
            List<String> manageRoles = jdbc.queryForList(
                    "SELECT r.name FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
                            + "WHERE rp.permission = 'INTEGRATION_SYNC_MANAGE' ORDER BY r.name",
                    String.class);
            assertEquals(List.of("ADMIN"), manageRoles);

            List<String> statusViewRoles = jdbc.queryForList(
                    "SELECT r.name FROM role_permissions rp JOIN roles r ON r.id = rp.role_id "
                            + "WHERE rp.permission = 'INTEGRATION_STATUS_VIEW' ORDER BY r.name",
                    String.class);
            assertEquals(Set.of("ADMIN", "PM"), Set.copyOf(statusViewRoles));

            // 2. rm_inbox_events constraints & idempotency
            String hash1 = "a".repeat(64);
            String hash2 = "b".repeat(64);

            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO rm_inbox_events (id, entity_type, external_id, payload_hash, normalized_payload) "
                            + "VALUES (?, 'UNKNOWN_TYPE', 'ext-1', ?, '{}'::jsonb)",
                    UUID.randomUUID(), hash1));

            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO rm_inbox_events (id, entity_type, external_id, payload_hash, normalized_payload, status) "
                            + "VALUES (?, 'SC', 'ext-1', ?, '{}'::jsonb, 'BAD_STATUS')",
                    UUID.randomUUID(), hash1));

            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO rm_inbox_events (id, entity_type, external_id, payload_hash, normalized_payload) "
                            + "VALUES (?, 'SC', 'ext-1', 'short-hash', '{}'::jsonb)",
                    UUID.randomUUID()));

            jdbc.update(
                    "INSERT INTO rm_inbox_events (id, entity_type, external_id, external_ref, payload_hash, normalized_payload, raw_payload) "
                            + "VALUES (?, 'SC', 'ext-1', 'SC-100', ?, '{\"sc\":\"SC-100\"}'::jsonb, '{\"raw\":true}'::jsonb)",
                    UUID.randomUUID(), hash1);

            // Duplicate (entity_type, external_id, payload_hash) rejected -> idempotency
            assertThrows(DuplicateKeyException.class, () -> jdbc.update(
                    "INSERT INTO rm_inbox_events (id, entity_type, external_id, external_ref, payload_hash, normalized_payload) "
                            + "VALUES (?, 'SC', 'ext-1', 'SC-100', ?, '{\"sc\":\"SC-100\"}'::jsonb)",
                    UUID.randomUUID(), hash1));

            // Same (entity_type, external_id) with new payload_hash allowed -> revision
            jdbc.update(
                    "INSERT INTO rm_inbox_events (id, entity_type, external_id, external_ref, payload_hash, normalized_payload) "
                            + "VALUES (?, 'SC', 'ext-1', 'SC-100', ?, '{\"sc\":\"SC-100\",\"rev\":2}'::jsonb)",
                    UUID.randomUUID(), hash2);

            // 3. rm_sync_cursors constraints
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO rm_sync_cursors (entity_type) VALUES ('BAD_CURSOR')"));

            jdbc.update("INSERT INTO rm_sync_cursors (entity_type, last_cursor, last_success_at) VALUES ('SC', NOW(), NOW())");
            assertThrows(DuplicateKeyException.class, () -> jdbc.update(
                    "INSERT INTO rm_sync_cursors (entity_type) VALUES ('SC')"));

            // 4. rm_sync_history additive columns & constraints
            UUID runId = UUID.randomUUID();
            jdbc.update(
                    "INSERT INTO rm_sync_history (id, sync_type, status) VALUES (?, 'RM_POLL', 'STARTED')",
                    runId);
            String defaultTrigger = jdbc.queryForObject(
                    "SELECT trigger_type FROM rm_sync_history WHERE id = ?",
                    String.class, runId);
            assertEquals("SCHEDULED", defaultTrigger);

            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO rm_sync_history (id, sync_type, status, trigger_type) VALUES (?, 'RM_POLL', 'STARTED', 'AUTO')",
                    UUID.randomUUID()));

            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                    "INSERT INTO rm_sync_history (id, sync_type, status, duration_ms) VALUES (?, 'RM_POLL', 'SUCCESS', -1)",
                    UUID.randomUUID()));

            // 5. Verify indexes exist
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = ? AND tablename = 'rm_inbox_events' "
                            + "AND indexname IN ('idx_rm_inbox_events_entity_status', 'idx_rm_inbox_events_external_ref')")) {
                ps.setString(1, schema);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(2, rs.getInt(1));
                }
            }
        });
    }
}
