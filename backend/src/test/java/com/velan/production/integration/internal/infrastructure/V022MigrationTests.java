package com.velan.production.integration.internal.infrastructure;

import com.velan.production.shared.persistence.DatabaseTestSupport;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V022MigrationTests {

    @Test
    void v022AppliesCleanlyExtendsOutboxEventsAndEnforcesStatusConstraint() throws Exception {
        var cfg = DatabaseTestSupport.requireDirectOrPooledUrl();
        DatabaseTestSupport.withIsolatedSchema(cfg, "velan_v022_test", (conn, schema) -> {
            Flyway flyway = Flyway.configure()
                    .dataSource(cfg.jdbcUrl(), cfg.username(), cfg.password())
                    .schemas(schema)
                    .locations("classpath:db/migration")
                    .validateOnMigrate(true)
                    .cleanDisabled(true)
                    .baselineOnMigrate(false)
                    .target("22")
                    .load();

            var result = flyway.migrate();
            assertEquals(22, result.migrationsExecuted, "Expected V001 through V022 executed");
            flyway.validate();

            JdbcTemplate jdbc = new JdbcTemplate(DatabaseTestSupport.getSharedDataSource(cfg, schema));

            // 1. Existing statuses and new AMBIGUOUS_TIMEOUT status are accepted
            UUID ambiguousId = UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO outbox_events
                        (id, aggregate_type, aggregate_id, event_type, payload, status,
                         last_error, last_http_status, attempt_started_at, ecr_report_number, ecr_report_id)
                    VALUES (?, 'QC_EXCEPTION', 'exc-1', 'ECR_EXCEPTION_RAISED', '{}'::jsonb, 'AMBIGUOUS_TIMEOUT',
                            'Read timed out', 504, NOW(), 'AGIPL-2026-ERR-00001', 'ecr-uuid-1')
                    """, ambiguousId);

            String savedStatus = jdbc.queryForObject(
                    "SELECT status FROM outbox_events WHERE id = ?", String.class, ambiguousId);
            assertEquals("AMBIGUOUS_TIMEOUT", savedStatus);

            // 2. Bad status values are still rejected
            assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    INSERT INTO outbox_events
                        (id, aggregate_type, aggregate_id, event_type, payload, status)
                    VALUES (?, 'QC_EXCEPTION', 'exc-bad', 'ECR_EXCEPTION_RAISED', '{}'::jsonb, 'UNKNOWN_STATUS')
                    """, UUID.randomUUID()));

            // 3. New indexes exist
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COUNT(*) FROM pg_indexes WHERE schemaname = ? AND tablename = 'outbox_events' "
                            + "AND indexname IN ('idx_outbox_events_attention_status', 'idx_outbox_events_dispatch_queue')")) {
                ps.setString(1, schema);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(2, rs.getInt(1));
                }
            }
        });
    }
}
